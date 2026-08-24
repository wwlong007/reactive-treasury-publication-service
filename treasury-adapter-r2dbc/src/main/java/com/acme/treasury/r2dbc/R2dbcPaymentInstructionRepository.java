package com.acme.treasury.r2dbc;

import com.acme.treasury.application.port.PaymentInstructionRepository;
import com.acme.treasury.domain.PaymentInstruction;
import io.r2dbc.spi.Parameters;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class R2dbcPaymentInstructionRepository implements PaymentInstructionRepository {
  private static final String COLUMNS =
      "id,tenant_id,client_reference,debit_account_id,beneficiary_name,beneficiary_account,amount,currency,status,required_approvals,approval_count,created_by,created_at,updated_at,version,creation_operation_id";
  private final DatabaseClient db;

  public R2dbcPaymentInstructionRepository(DatabaseClient db) {
    this.db = db;
  }

  @Override
  public Mono<PaymentInstruction> insert(PaymentInstruction payment) {
    return db.sql(
            "insert into payment_instruction ("
                + COLUMNS
                + ") values"
                + " (:id,:tenant,:ref,:account,:name,:beneficiary,:amount,:currency,:status,:required,:count,:actor,:created,:updated,:version,:operation)"
                + " on conflict (tenant_id, client_reference) do nothing")
        .bind("id", payment.id())
        .bind("tenant", payment.tenantId().value())
        .bind("ref", payment.clientReference())
        .bind("account", payment.debitAccountId())
        .bind("name", payment.beneficiaryName())
        .bind("beneficiary", payment.beneficiaryAccount())
        .bind("amount", payment.amount().amount())
        .bind("currency", payment.amount().currency().getCurrencyCode())
        .bind("status", payment.status().name())
        .bind("required", payment.requiredApprovals())
        .bind("count", payment.approvalCount())
        .bind("actor", payment.createdBy())
        .bind("created", payment.createdAt())
        .bind("updated", payment.updatedAt())
        .bind("version", payment.version())
        .bind(
            "operation",
            payment.creationOperationId() == null
                ? Parameters.in(UUID.class)
                : payment.creationOperationId())
        .fetch()
        .rowsUpdated()
        .thenReturn(payment);
  }

  @Override
  public Mono<PaymentInstruction> update(PaymentInstruction payment) {
    return db.sql(
            "update payment_instruction set"
                + " status=:status,required_approvals=:required,approval_count=:count,updated_at=:updated,version=:next"
                + " where id=:id and version=:version")
        .bind("status", payment.status().name())
        .bind("required", payment.requiredApprovals())
        .bind("count", payment.approvalCount())
        .bind("updated", payment.updatedAt())
        .bind("next", payment.version())
        .bind("id", payment.id())
        .bind("version", payment.version() - 1)
        .fetch()
        .rowsUpdated()
        .flatMap(
            rows ->
                rows == 1
                    ? Mono.just(payment)
                    : Mono.error(
                        new OptimisticLockingFailureException(
                            "payment was concurrently modified")));
  }

  @Override
  public Mono<PaymentInstruction> findById(UUID id) {
    return db.sql("select " + COLUMNS + " from payment_instruction where id=:id")
        .bind("id", id)
        .map((row, metadata) -> RowMappings.payment(row))
        .one();
  }

  @Override
  public Mono<PaymentInstruction> lockById(UUID id) {
    return db.sql("select " + COLUMNS + " from payment_instruction where id=:id for update")
        .bind("id", id)
        .map((row, metadata) -> RowMappings.payment(row))
        .one();
  }

  @Override
  public Mono<PaymentInstruction> findByClientReference(String reference) {
    return db.sql("select " + COLUMNS + " from payment_instruction where client_reference=:ref")
        .bind("ref", reference)
        .map((row, metadata) -> RowMappings.payment(row))
        .one();
  }

  @Override
  public Flux<PaymentInstruction> findAll(int limit, int offset) {
    return db.sql(
            "select "
                + COLUMNS
                + " from payment_instruction order by created_at desc,id limit :limit offset"
                + " :offset")
        .bind("limit", limit)
        .bind("offset", offset)
        .map((row, metadata) -> RowMappings.payment(row))
        .all();
  }
}
