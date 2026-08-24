package com.acme.treasury.r2dbc;

import com.acme.treasury.application.port.ReservationLedgerRepository;
import com.acme.treasury.domain.Money;
import com.acme.treasury.domain.ReservationEntry;
import com.acme.treasury.domain.TenantId;
import java.util.Currency;
import java.util.UUID;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public final class R2dbcReservationLedgerRepository implements ReservationLedgerRepository {
  private final DatabaseClient db;

  public R2dbcReservationLedgerRepository(DatabaseClient db) {
    this.db = db;
  }

  @Override
  public Mono<ReservationEntry> insert(ReservationEntry entry) {
    return db.sql(
            "insert into"
                + " reservation_ledger(id,tenant_id,operation_id,payment_id,account_id,effect,amount,currency,created_at)"
                + " values(:id,:tenant,:operation,:payment,:account,:effect,:amount,:currency,:created)")
        .bind("id", entry.id())
        .bind("tenant", entry.tenantId().value())
        .bind("operation", entry.operationId())
        .bind("payment", entry.paymentId())
        .bind("account", entry.accountId())
        .bind("effect", entry.effect().name())
        .bind("amount", entry.amount().amount())
        .bind("currency", entry.amount().currency().getCurrencyCode())
        .bind("created", entry.createdAt())
        .fetch()
        .rowsUpdated()
        .thenReturn(entry);
  }

  @Override
  public Flux<ReservationEntry> findByPaymentId(UUID paymentId) {
    return db.sql(
            "select"
                + " id,tenant_id,operation_id,payment_id,account_id,effect,amount,currency,created_at"
                + " from reservation_ledger where payment_id=:payment order by created_at,id")
        .bind("payment", paymentId)
        .map(
            (row, metadata) ->
                new ReservationEntry(
                    row.get("id", UUID.class),
                    new TenantId(row.get("tenant_id", UUID.class)),
                    row.get("operation_id", UUID.class),
                    row.get("payment_id", UUID.class),
                    row.get("account_id", UUID.class),
                    ReservationEntry.Effect.valueOf(row.get("effect", String.class)),
                    new Money(
                        row.get("amount", java.math.BigDecimal.class),
                        Currency.getInstance(row.get("currency", String.class))),
                    row.get("created_at", java.time.Instant.class)))
        .all();
  }
}
