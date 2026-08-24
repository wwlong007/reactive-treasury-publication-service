package com.acme.treasury.application;

import com.acme.treasury.application.port.*;
import com.acme.treasury.domain.*;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import reactor.core.publisher.Mono;

/** Coordinates payment commands with their persistent operation records. */
@Service
public final class PaymentOperationCoordinator {
  private static final Duration RETRY_DELAY = Duration.ofMillis(25);
  private static final int MAX_OBSERVE_RETRIES = 16;

  private final CashAccountRepository accounts;
  private final PaymentInstructionRepository payments;
  private final ApprovalRepository approvals;
  private final PaymentOperationRepository operations;
  private final ReservationLedgerRepository ledger;
  private final ComplianceAuditService audits;
  private final RiskAssessmentPort risk;
  private final TenantContext tenants;
  private final ActorContext actors;
  private final Clock clock;
  private final Duration lease;
  private final TransactionalOperator transaction;
  private final TransactionalOperator independentTransaction;

  public PaymentOperationCoordinator(
      CashAccountRepository accounts,
      PaymentInstructionRepository payments,
      ApprovalRepository approvals,
      PaymentOperationRepository operations,
      ReservationLedgerRepository ledger,
      ComplianceAuditService audits,
      RiskAssessmentPort risk,
      TenantContext tenants,
      ActorContext actors,
      Clock clock,
      ReactiveTransactionManager transactionManager,
      @Value("${treasury.payment-operation.lease-ms:250}") long leaseMillis) {
    this.accounts = accounts;
    this.payments = payments;
    this.approvals = approvals;
    this.operations = operations;
    this.ledger = ledger;
    this.audits = audits;
    this.risk = risk;
    this.tenants = tenants;
    this.actors = actors;
    this.clock = clock;
    this.lease = Duration.ofMillis(leaseMillis);
    this.transaction = TransactionalOperator.create(transactionManager);
    var independent =
        new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.independentTransaction = TransactionalOperator.create(transactionManager, independent);
  }

  public Mono<PaymentInstruction> create(PaymentCommands.Create command) {
    return Mono.zip(tenants.currentTenant(), actors.currentActor())
        .flatMap(
            identity ->
                register(
                        identity.getT1(),
                        PaymentOperation.CommandKind.CREATE,
                        CommandFingerprint.createKey(command.clientReference()),
                        CommandFingerprint.create(command),
                        UUID.randomUUID())
                    .flatMap(
                        operation ->
                            advanceCreate(
                                operation,
                                command,
                                identity.getT1(),
                                identity.getT2(),
                                UUID.randomUUID(),
                                0)));
  }

  public Mono<PaymentInstruction> decide(PaymentCommands.Decide command) {
    return Mono.zip(tenants.currentTenant(), actors.currentActor())
        .flatMap(
            identity ->
                register(
                        identity.getT1(),
                        PaymentOperation.CommandKind.DECIDE,
                        CommandFingerprint.decideKey(command.paymentId(), identity.getT2()),
                        CommandFingerprint.decide(command),
                        command.paymentId())
                    .flatMap(
                        operation ->
                            advanceDecision(
                                operation,
                                command,
                                identity.getT1(),
                                identity.getT2(),
                                UUID.randomUUID(),
                                0)));
  }

  private Mono<PaymentOperation> register(
      TenantId tenant, PaymentOperation.CommandKind kind, String key, String hash, UUID paymentId) {
    var now = clock.instant();
    var initial =
        new PaymentOperation(
            UUID.randomUUID(),
            tenant,
            kind,
            key,
            hash,
            paymentId,
            PaymentOperation.Phase.RECEIVED,
            null,
            null,
            null,
            0,
            null,
            null,
            now,
            now);
    return inTransaction(
        operations
            .register(initial)
            .flatMap(
                existing -> {
                  if (!existing.payloadHash().equals(hash))
                    return Mono.error(
                        new DomainConflict("operation key was reused with different payload"));
                  if (existing.commandKind() != kind)
                    return Mono.error(
                        new DomainConflict("operation key has different command kind"));
                  return Mono.just(existing);
                }));
  }

  private Mono<PaymentInstruction> advanceCreate(
      PaymentOperation operation,
      PaymentCommands.Create command,
      TenantId tenant,
      String actor,
      UUID owner,
      int attempts) {
    if (operation.isPublished()) return publishedResult(operation);
    return claimOrObserve(operation, owner)
        .flatMap(
            current -> {
              if (current.isPublished()) return publishedResult(current);
              if (!current.isOwnedBy(owner))
                return retryCreate(current, command, tenant, actor, attempts);
              return switch (current.phase()) {
                case RECEIVED ->
                    validateCreate(current, command, tenant, actor, owner)
                        .flatMap(
                            next -> advanceCreate(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryCreate(current, command, tenant, actor, attempts));
                case VALIDATED ->
                    audit(current, actor, owner)
                        .flatMap(
                            next -> advanceCreate(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryCreate(current, command, tenant, actor, attempts));
                case AUDITED ->
                    publishCreate(current, command, tenant, actor, owner)
                        .flatMap(
                            next -> advanceCreate(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryCreate(current, command, tenant, actor, attempts));
                case PUBLISHED -> publishedResult(current);
              };
            });
  }

  private Mono<PaymentInstruction> advanceDecision(
      PaymentOperation operation,
      PaymentCommands.Decide command,
      TenantId tenant,
      String actor,
      UUID owner,
      int attempts) {
    if (operation.isPublished()) return publishedResult(operation);
    return claimOrObserve(operation, owner)
        .flatMap(
            current -> {
              if (current.isPublished()) return publishedResult(current);
              if (!current.isOwnedBy(owner))
                return retryDecision(current, command, tenant, actor, attempts);
              return switch (current.phase()) {
                case RECEIVED ->
                    inTransaction(operations.validate(current.id(), owner, current.fence(), 0))
                        .flatMap(
                            next -> advanceDecision(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryDecision(current, command, tenant, actor, attempts));
                case VALIDATED ->
                    audit(current, actor, owner)
                        .flatMap(
                            next -> advanceDecision(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryDecision(current, command, tenant, actor, attempts));
                case AUDITED ->
                    publishDecision(current, command, tenant, actor, owner)
                        .flatMap(
                            next -> advanceDecision(next, command, tenant, actor, owner, attempts))
                        .switchIfEmpty(retryDecision(current, command, tenant, actor, attempts));
                case PUBLISHED -> publishedResult(current);
              };
            });
  }

  private Mono<PaymentOperation> claimOrObserve(PaymentOperation operation, UUID owner) {
    return inTransaction(operations.claim(operation.id(), owner, lease))
        .switchIfEmpty(inTransaction(operations.findById(operation.id())));
  }

  private Mono<PaymentOperation> validateCreate(
      PaymentOperation operation,
      PaymentCommands.Create command,
      TenantId tenant,
      String actor,
      UUID owner) {
    return inTransaction(
            accounts
                .findByReference(command.debitAccountReference())
                .switchIfEmpty(Mono.error(new AccountNotFound(command.debitAccountReference()))))
        .flatMap(
            account -> {
              var candidate =
                  new PaymentInstruction(
                      operation.paymentId(),
                      tenant,
                      command.clientReference(),
                      account.id(),
                      command.beneficiaryName(),
                      command.beneficiaryAccount(),
                      new Money(
                          command.amount(), java.util.Currency.getInstance(command.currency())),
                      PaymentInstruction.Status.PENDING_RISK,
                      1,
                      0,
                      actor,
                      clock.instant(),
                      clock.instant(),
                      0,
                      operation.id());
              return risk.assess(candidate)
                  .flatMap(
                      decision ->
                          inTransaction(
                              operations.validate(
                                  operation.id(),
                                  owner,
                                  operation.fence(),
                                  decision.accepted() ? decision.requiredApprovals() : 0)));
            });
  }

  private Mono<PaymentOperation> audit(PaymentOperation operation, String actor, UUID owner) {
    return inIndependentTransaction(
        audits
            .ensureOperationAudit(operation, actor)
            .onErrorResume(
                DataIntegrityViolationException.class,
                ignored -> audits.ensureOperationAudit(operation, actor))
            .then(operations.markAudited(operation.id(), owner, operation.fence())));
  }

  private Mono<PaymentOperation> publishCreate(
      PaymentOperation operation,
      PaymentCommands.Create command,
      TenantId tenant,
      String actor,
      UUID owner) {
    if (operation.requiredApprovals() == null)
      return Mono.error(new IllegalStateException("validated create is missing risk outcome"));
    if (operation.requiredApprovals() == 0) {
      return inTransaction(
          operations
              .lockById(operation.id())
              .flatMap(
                  locked ->
                      current(locked, operation, owner, PaymentOperation.Phase.AUDITED)
                          ? operations.publish(
                              locked.id(),
                              owner,
                              locked.fence(),
                              PaymentOperation.Outcome.DECLINED,
                              null)
                          : Mono.empty()));
    }
    return inTransaction(
        operations
            .lockById(operation.id())
            .flatMap(
                locked -> {
                  if (!current(locked, operation, owner, PaymentOperation.Phase.AUDITED))
                    return Mono.empty();
                  return accounts
                      .lockByReference(command.debitAccountReference())
                      .switchIfEmpty(
                          Mono.error(new AccountNotFound(command.debitAccountReference())))
                      .flatMap(
                          account -> {
                            var payment =
                                new PaymentInstruction(
                                    locked.paymentId(),
                                    tenant,
                                    command.clientReference(),
                                    account.id(),
                                    command.beneficiaryName(),
                                    command.beneficiaryAccount(),
                                    new Money(
                                        command.amount(),
                                        java.util.Currency.getInstance(command.currency())),
                                    PaymentInstruction.Status.AWAITING_APPROVAL,
                                    locked.requiredApprovals(),
                                    0,
                                    actor,
                                    clock.instant(),
                                    clock.instant(),
                                    0,
                                    locked.id());
                            return payments
                                .findById(locked.paymentId())
                                .switchIfEmpty(payments.insert(payment))
                                .flatMap(
                                    saved ->
                                        ledger
                                            .insert(
                                                new ReservationEntry(
                                                    UUID.randomUUID(),
                                                    tenant,
                                                    locked.id(),
                                                    saved.id(),
                                                    account.id(),
                                                    ReservationEntry.Effect.RESERVE,
                                                    saved.amount(),
                                                    clock.instant()))
                                            .then(
                                                accounts.save(
                                                    account.reserve(
                                                        saved.amount(), clock.instant())))
                                            .then(
                                                operations.publish(
                                                    locked.id(),
                                                    owner,
                                                    locked.fence(),
                                                    PaymentOperation.Outcome.APPLIED,
                                                    saved.version())));
                          });
                }));
  }

  private Mono<PaymentOperation> publishDecision(
      PaymentOperation operation,
      PaymentCommands.Decide command,
      TenantId tenant,
      String actor,
      UUID owner) {
    return inTransaction(
        operations
            .lockById(operation.id())
            .flatMap(
                locked -> {
                  if (!current(locked, operation, owner, PaymentOperation.Phase.AUDITED))
                    return Mono.empty();
                  return payments
                      .lockById(command.paymentId())
                      .switchIfEmpty(Mono.error(new PaymentNotFound(command.paymentId())))
                      .flatMap(
                          payment -> {
                            if (payment.status() != PaymentInstruction.Status.AWAITING_APPROVAL) {
                              return operations.publish(
                                  locked.id(),
                                  owner,
                                  locked.fence(),
                                  PaymentOperation.Outcome.CONFLICTED,
                                  payment.version());
                            }
                            return approvals
                                .exists(payment.id(), actor)
                                .flatMap(
                                    exists -> {
                                      if (exists)
                                        return operations.publish(
                                            locked.id(),
                                            owner,
                                            locked.fence(),
                                            PaymentOperation.Outcome.CONFLICTED,
                                            payment.version());
                                      var decision =
                                          command.decision() == PaymentCommands.Decision.APPROVE
                                              ? ApprovalRecord.Decision.APPROVE
                                              : ApprovalRecord.Decision.REJECT;
                                      var approval =
                                          new ApprovalRecord(
                                              UUID.randomUUID(),
                                              tenant,
                                              payment.id(),
                                              actor,
                                              decision,
                                              command.comment(),
                                              clock.instant(),
                                              locked.id());
                                      var next =
                                          decision == ApprovalRecord.Decision.APPROVE
                                              ? payment.approve(clock.instant())
                                              : payment.reject(clock.instant());
                                      Mono<PaymentOperation> publish =
                                          approvals
                                              .insert(approval)
                                              .then(payments.update(next))
                                              .flatMap(
                                                  saved -> {
                                                    if (decision
                                                        == ApprovalRecord.Decision.APPROVE) {
                                                      return operations.publish(
                                                          locked.id(),
                                                          owner,
                                                          locked.fence(),
                                                          PaymentOperation.Outcome.APPLIED,
                                                          saved.version());
                                                    }
                                                    return accounts
                                                        .lockById(saved.debitAccountId())
                                                        .switchIfEmpty(
                                                            Mono.error(
                                                                new AccountNotFound(
                                                                    saved
                                                                        .debitAccountId()
                                                                        .toString())))
                                                        .flatMap(
                                                            account ->
                                                                ledger
                                                                    .insert(
                                                                        new ReservationEntry(
                                                                            UUID.randomUUID(),
                                                                            tenant,
                                                                            locked.id(),
                                                                            saved.id(),
                                                                            account.id(),
                                                                            ReservationEntry.Effect
                                                                                .RELEASE,
                                                                            saved.amount(),
                                                                            clock.instant()))
                                                                    .then(
                                                                        accounts.save(
                                                                            account.release(
                                                                                saved.amount(),
                                                                                clock.instant())))
                                                                    .then(
                                                                        operations.publish(
                                                                            locked.id(),
                                                                            owner,
                                                                            locked.fence(),
                                                                            PaymentOperation.Outcome
                                                                                .APPLIED,
                                                                            saved.version())));
                                                  });
                                      return publish;
                                    });
                          });
                }));
  }

  private boolean current(
      PaymentOperation locked,
      PaymentOperation expected,
      UUID owner,
      PaymentOperation.Phase phase) {
    return locked.phase() == phase && locked.fence() == expected.fence();
  }

  private Mono<PaymentInstruction> retryCreate(
      PaymentOperation operation,
      PaymentCommands.Create command,
      TenantId tenant,
      String actor,
      int attempts) {
    if (attempts >= MAX_OBSERVE_RETRIES)
      return Mono.error(new DomainConflict("operation is still owned by another claimant"));
    return Mono.delay(RETRY_DELAY)
        .then(inTransaction(operations.findById(operation.id())))
        .flatMap(
            current ->
                advanceCreate(current, command, tenant, actor, UUID.randomUUID(), attempts + 1));
  }

  private Mono<PaymentInstruction> retryDecision(
      PaymentOperation operation,
      PaymentCommands.Decide command,
      TenantId tenant,
      String actor,
      int attempts) {
    if (attempts >= MAX_OBSERVE_RETRIES)
      return Mono.error(new DomainConflict("operation is still owned by another claimant"));
    return Mono.delay(RETRY_DELAY)
        .then(inTransaction(operations.findById(operation.id())))
        .flatMap(
            current ->
                advanceDecision(current, command, tenant, actor, UUID.randomUUID(), attempts + 1));
  }

  private Mono<PaymentInstruction> publishedResult(PaymentOperation operation) {
    if (operation.outcome() == PaymentOperation.Outcome.APPLIED) {
      return inTransaction(
          payments
              .findById(operation.paymentId())
              .switchIfEmpty(Mono.error(new PaymentNotFound(operation.paymentId()))));
    }
    String reason =
        operation.outcome() == PaymentOperation.Outcome.DECLINED
            ? "risk rejected payment command"
            : "payment command lost the state transition";
    return Mono.error(new DomainConflict(reason));
  }

  private <T> Mono<T> inTransaction(Mono<T> action) {
    return transaction.transactional(action);
  }

  private <T> Mono<T> inIndependentTransaction(Mono<T> action) {
    return independentTransaction.transactional(action);
  }
}
