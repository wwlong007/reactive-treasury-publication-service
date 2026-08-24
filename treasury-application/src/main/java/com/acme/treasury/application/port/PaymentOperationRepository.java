package com.acme.treasury.application.port;

import com.acme.treasury.domain.PaymentOperation;
import java.time.Duration;
import java.util.UUID;
import reactor.core.publisher.Mono;

public interface PaymentOperationRepository {
  Mono<PaymentOperation> register(PaymentOperation operation);

  Mono<PaymentOperation> findById(UUID id);

  Mono<PaymentOperation> lockById(UUID id);

  Mono<PaymentOperation> claim(UUID id, UUID owner, Duration lease);

  Mono<PaymentOperation> validate(UUID id, UUID owner, long fence, int requiredApprovals);

  Mono<PaymentOperation> markAudited(UUID id, UUID owner, long fence);

  Mono<PaymentOperation> publish(
      UUID id, UUID owner, long fence, PaymentOperation.Outcome outcome, Long paymentVersion);
}
