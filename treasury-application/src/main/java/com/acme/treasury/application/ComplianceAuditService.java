package com.acme.treasury.application;

import com.acme.treasury.application.port.ComplianceAuditRepository;
import com.acme.treasury.application.port.TenantContext;
import com.acme.treasury.domain.ComplianceAudit;
import com.acme.treasury.domain.PaymentOperation;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/** Application service for compliance audit records. */
@Service
public class ComplianceAuditService {
  private final ComplianceAuditRepository repository;
  private final TenantContext tenantContext;
  private final Clock clock;

  public ComplianceAuditService(
      ComplianceAuditRepository repository, TenantContext tenantContext, Clock clock) {
    this.repository = repository;
    this.tenantContext = tenantContext;
    this.clock = clock;
  }

  public Mono<ComplianceAudit> record(
      String eventType,
      String aggregateType,
      UUID aggregateId,
      String actor,
      Map<String, String> attributes) {
    return tenantContext
        .currentTenant()
        .flatMap(
            tenant ->
                repository.insert(
                    new ComplianceAudit(
                        UUID.randomUUID(),
                        tenant,
                        eventType,
                        aggregateType,
                        aggregateId,
                        actor,
                        attributes,
                        clock.instant())));
  }

  public Mono<ComplianceAudit> ensureOperationAudit(PaymentOperation operation, String actor) {
    return repository
        .findByOperationId(operation.id())
        .switchIfEmpty(
            tenantContext
                .currentTenant()
                .flatMap(
                    tenant ->
                        repository.insert(
                            new ComplianceAudit(
                                UUID.randomUUID(),
                                tenant,
                                "PAYMENT_COMMAND_VALIDATED",
                                "PAYMENT",
                                operation.paymentId(),
                                actor,
                                Map.of(
                                    "command",
                                    operation.commandKind().name(),
                                    "operation",
                                    operation.id().toString()),
                                clock.instant(),
                                operation.id()))));
  }
}
