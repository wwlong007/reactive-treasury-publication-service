package com.acme.treasury.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Persistent journal entry for a client-visible payment command. */
public record PaymentOperation(
    UUID id,
    TenantId tenantId,
    CommandKind commandKind,
    String operationKey,
    String payloadHash,
    UUID paymentId,
    Phase phase,
    Outcome outcome,
    UUID ownerToken,
    Instant leaseUntil,
    long fence,
    Integer requiredApprovals,
    Long publishedPaymentVersion,
    Instant createdAt,
    Instant updatedAt) {

  public enum CommandKind {
    CREATE,
    DECIDE
  }

  public enum Phase {
    RECEIVED,
    VALIDATED,
    AUDITED,
    PUBLISHED
  }

  public enum Outcome {
    APPLIED,
    DECLINED,
    CONFLICTED
  }

  public PaymentOperation {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(commandKind, "commandKind");
    Objects.requireNonNull(operationKey, "operationKey");
    Objects.requireNonNull(payloadHash, "payloadHash");
    Objects.requireNonNull(paymentId, "paymentId");
    Objects.requireNonNull(phase, "phase");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
    if (operationKey.isBlank()) throw new IllegalArgumentException("operationKey is blank");
    if (payloadHash.length() != 64)
      throw new IllegalArgumentException("payload hash must be sha-256");
    if (fence < 0) throw new IllegalArgumentException("fence is negative");
    if (phase == Phase.PUBLISHED && outcome == null)
      throw new IllegalArgumentException("published operation needs outcome");
  }

  public boolean isPublished() {
    return phase == Phase.PUBLISHED;
  }

  public boolean isOwnedBy(UUID token) {
    return token != null && token.equals(ownerToken);
  }
}
