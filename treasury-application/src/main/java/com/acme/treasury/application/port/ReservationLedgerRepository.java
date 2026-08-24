package com.acme.treasury.application.port;

import com.acme.treasury.domain.ReservationEntry;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ReservationLedgerRepository {
  Mono<ReservationEntry> insert(ReservationEntry entry);

  Flux<ReservationEntry> findByPaymentId(UUID paymentId);
}
