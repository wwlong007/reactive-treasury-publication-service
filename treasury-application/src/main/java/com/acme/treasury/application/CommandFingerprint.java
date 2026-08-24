package com.acme.treasury.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Canonical command identity and payload hashing. */
final class CommandFingerprint {
  private CommandFingerprint() {}

  static String createKey(String clientReference) {
    return "CREATE:" + clientReference;
  }

  static String decideKey(UUID paymentId, String actor) {
    return "DECIDE:" + paymentId + ":" + actor;
  }

  static String create(PaymentCommands.Create command) {
    return sha256(
        join(
            command.clientReference(),
            command.debitAccountReference(),
            command.beneficiaryName(),
            command.beneficiaryAccount(),
            canonicalAmount(command.amount()),
            command.currency()));
  }

  static String decide(PaymentCommands.Decide command) {
    return sha256(
        join(
            command.paymentId().toString(),
            command.decision().name(),
            nullToEmpty(command.comment())));
  }

  private static String canonicalAmount(BigDecimal amount) {
    return amount.setScale(2).toPlainString();
  }

  private static String join(String... values) {
    return String.join("\u001f", values);
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static String sha256(String source) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
