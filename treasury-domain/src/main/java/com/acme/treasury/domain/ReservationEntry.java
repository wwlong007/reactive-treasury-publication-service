package com.acme.treasury.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable funding effect associated with the command that published it. */
public record ReservationEntry(
    UUID id,
    TenantId tenantId,
    UUID operationId,
    UUID paymentId,
    UUID accountId,
    Effect effect,
    Money amount,
    Instant createdAt) {
  public enum Effect {
    RESERVE,
    RELEASE
  }

  public ReservationEntry {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(operationId, "operationId");
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(accountId, "accountId");
    Objects.requireNonNull(effect, "effect");
    Objects.requireNonNull(amount, "amount");
    Objects.requireNonNull(createdAt, "createdAt");
    if (!amount.isPositive()) throw new IllegalArgumentException("ledger amount must be positive");
  }
}
