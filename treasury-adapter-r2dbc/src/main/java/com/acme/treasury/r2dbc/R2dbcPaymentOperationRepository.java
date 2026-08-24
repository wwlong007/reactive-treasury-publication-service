package com.acme.treasury.r2dbc;

import com.acme.treasury.application.port.PaymentOperationRepository;
import com.acme.treasury.domain.PaymentOperation;
import com.acme.treasury.domain.TenantId;
import io.r2dbc.spi.Row;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public final class R2dbcPaymentOperationRepository implements PaymentOperationRepository {
  private static final String COLUMNS =
      "id,tenant_id,command_kind,operation_key,payload_hash,payment_id,phase,outcome,owner_token,lease_until,fence,required_approvals,published_payment_version,created_at,updated_at";
  private final DatabaseClient db;

  public R2dbcPaymentOperationRepository(DatabaseClient db) {
    this.db = db;
  }

  @Override
  public Mono<PaymentOperation> register(PaymentOperation operation) {
    return db.sql(
            "insert into payment_operation("
                + COLUMNS
                + ") values(:id,:tenant,:kind,:key,:hash,:payment,:phase,:outcome,:owner,:lease,:fence,:approvals,:version,:created,:updated)"
                + " on conflict(tenant_id,command_kind,operation_key) do update set"
                + " updated_at=payment_operation.updated_at returning "
                + COLUMNS)
        .bind("id", operation.id())
        .bind("tenant", operation.tenantId().value())
        .bind("kind", operation.commandKind().name())
        .bind("key", operation.operationKey())
        .bind("hash", operation.payloadHash())
        .bind("payment", operation.paymentId())
        .bind("phase", operation.phase().name())
        .bind("outcome", nullable(operation.outcome(), io.r2dbc.spi.R2dbcType.VARCHAR))
        .bind("owner", nullable(operation.ownerToken(), UUID.class))
        .bind(
            "lease",
            nullable(operation.leaseUntil(), io.r2dbc.spi.R2dbcType.TIMESTAMP_WITH_TIME_ZONE))
        .bind("fence", operation.fence())
        .bind("approvals", nullable(operation.requiredApprovals(), io.r2dbc.spi.R2dbcType.INTEGER))
        .bind(
            "version", nullable(operation.publishedPaymentVersion(), io.r2dbc.spi.R2dbcType.BIGINT))
        .bind("created", operation.createdAt())
        .bind("updated", operation.updatedAt())
        .map((row, metadata) -> map(row))
        .one();
  }

  @Override
  public Mono<PaymentOperation> findById(UUID id) {
    return select("where id=:id").bind("id", id).map((row, metadata) -> map(row)).one();
  }

  @Override
  public Mono<PaymentOperation> lockById(UUID id) {
    return select("where id=:id for update").bind("id", id).map((row, metadata) -> map(row)).one();
  }

  @Override
  public Mono<PaymentOperation> claim(UUID id, UUID owner, Duration lease) {
    return db.sql(
            "update payment_operation set owner_token=:owner, lease_until=clock_timestamp() +"
                + " (:millis * interval '1 millisecond'), updated_at=clock_timestamp() where id=:id"
                + " and phase <> 'PUBLISHED' and (lease_until is null or lease_until <"
                + " clock_timestamp() or owner_token=:owner) returning "
                + COLUMNS)
        .bind("id", id)
        .bind("owner", owner)
        .bind("millis", lease.toMillis())
        .map((row, metadata) -> map(row))
        .one();
  }

  @Override
  public Mono<PaymentOperation> validate(UUID id, UUID owner, long fence, int requiredApprovals) {
    return transition(
            "update payment_operation set phase='VALIDATED', required_approvals=:approvals,"
                + " updated_at=clock_timestamp() where id=:id and owner_token=:owner and"
                + " fence=:fence and phase='RECEIVED' returning "
                + COLUMNS,
            id,
            owner,
            fence)
        .bind("approvals", requiredApprovals)
        .map((row, metadata) -> map(row))
        .one();
  }

  @Override
  public Mono<PaymentOperation> markAudited(UUID id, UUID owner, long fence) {
    return transition(
            "update payment_operation set phase='AUDITED', updated_at=clock_timestamp() where"
                + " id=:id and owner_token=:owner and fence=:fence and phase='VALIDATED' returning "
                + COLUMNS,
            id,
            owner,
            fence)
        .map((row, metadata) -> map(row))
        .one();
  }

  @Override
  public Mono<PaymentOperation> publish(
      UUID id, UUID owner, long fence, PaymentOperation.Outcome outcome, Long paymentVersion) {
    return db.sql(
            "update payment_operation set phase='PUBLISHED', outcome=:outcome,"
                + " published_payment_version=:version, updated_at=clock_timestamp() where id=:id"
                + " and phase='AUDITED' returning "
                + COLUMNS)
        .bind("id", id)
        .bind("outcome", outcome.name())
        .bind("version", nullable(paymentVersion, io.r2dbc.spi.R2dbcType.BIGINT))
        .map((row, metadata) -> map(row))
        .one();
  }

  private DatabaseClient.GenericExecuteSpec select(String suffix) {
    return db.sql("select " + COLUMNS + " from payment_operation " + suffix);
  }

  private DatabaseClient.GenericExecuteSpec transition(
      String sql, UUID id, UUID owner, long fence) {
    return db.sql(sql).bind("id", id).bind("owner", owner).bind("fence", fence);
  }

  private static Object nullable(Object value, Object type) {
    if (value != null) return value;
    return type instanceof Class<?> javaType
        ? io.r2dbc.spi.Parameters.in(javaType)
        : io.r2dbc.spi.Parameters.in((io.r2dbc.spi.Type) type);
  }

  private static PaymentOperation map(Row row) {
    return new PaymentOperation(
        row.get("id", UUID.class),
        new TenantId(row.get("tenant_id", UUID.class)),
        PaymentOperation.CommandKind.valueOf(row.get("command_kind", String.class)),
        row.get("operation_key", String.class),
        row.get("payload_hash", String.class),
        row.get("payment_id", UUID.class),
        PaymentOperation.Phase.valueOf(row.get("phase", String.class)),
        nullableOutcome(row.get("outcome", String.class)),
        row.get("owner_token", UUID.class),
        row.get("lease_until", Instant.class),
        row.get("fence", Long.class),
        row.get("required_approvals", Integer.class),
        row.get("published_payment_version", Long.class),
        row.get("created_at", Instant.class),
        row.get("updated_at", Instant.class));
  }

  private static PaymentOperation.Outcome nullableOutcome(String value) {
    return value == null ? null : PaymentOperation.Outcome.valueOf(value);
  }
}
