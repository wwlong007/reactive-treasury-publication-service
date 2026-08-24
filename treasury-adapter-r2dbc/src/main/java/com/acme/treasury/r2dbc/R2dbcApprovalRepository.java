package com.acme.treasury.r2dbc;

import com.acme.treasury.application.port.ApprovalRepository;
import com.acme.treasury.domain.ApprovalRecord;
import com.acme.treasury.domain.TenantId;
import io.r2dbc.spi.Parameters;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public class R2dbcApprovalRepository implements ApprovalRepository {
  private final DatabaseClient db;

  public R2dbcApprovalRepository(DatabaseClient db) {
    this.db = db;
  }

  @Override
  public Mono<ApprovalRecord> insert(ApprovalRecord approval) {
    return db.sql(
            "insert into"
                + " approval_record(id,tenant_id,payment_id,approver,decision,comment,decided_at,operation_id)"
                + " values(:id,:tenant,:payment,:actor,:decision,:comment,:at,:operation)")
        .bind("id", approval.id())
        .bind("tenant", approval.tenantId().value())
        .bind("payment", approval.paymentId())
        .bind("actor", approval.approver())
        .bind("decision", approval.decision().name())
        .bind("comment", approval.comment() == null ? "" : approval.comment())
        .bind("at", approval.decidedAt())
        .bind(
            "operation",
            approval.operationId() == null ? Parameters.in(UUID.class) : approval.operationId())
        .fetch()
        .rowsUpdated()
        .thenReturn(approval);
  }

  @Override
  public Mono<Boolean> exists(UUID paymentId, String actor) {
    return db.sql(
            "select exists(select 1 from approval_record where payment_id=:payment and"
                + " approver=:actor) present")
        .bind("payment", paymentId)
        .bind("actor", actor)
        .map((row, metadata) -> row.get("present", Boolean.class))
        .one()
        .defaultIfEmpty(false);
  }

  @Override
  public Flux<ApprovalRecord> findByPaymentId(UUID paymentId) {
    return db.sql(
            "select id,tenant_id,payment_id,approver,decision,comment,decided_at,operation_id from"
                + " approval_record where payment_id=:payment order by decided_at,id")
        .bind("payment", paymentId)
        .map(
            (row, metadata) ->
                new ApprovalRecord(
                    row.get("id", UUID.class),
                    new TenantId(row.get("tenant_id", UUID.class)),
                    row.get("payment_id", UUID.class),
                    row.get("approver", String.class),
                    ApprovalRecord.Decision.valueOf(row.get("decision", String.class)),
                    row.get("comment", String.class),
                    row.get("decided_at", java.time.Instant.class),
                    row.get("operation_id", UUID.class)))
        .all();
  }
}
