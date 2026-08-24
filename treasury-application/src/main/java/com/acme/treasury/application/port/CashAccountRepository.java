package com.acme.treasury.application.port;

import com.acme.treasury.domain.CashAccount;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface CashAccountRepository {
  Mono<CashAccount> findById(UUID id);

  Mono<CashAccount> lockById(UUID id);

  Mono<CashAccount> findByReference(String reference);

  Mono<CashAccount> lockByReference(String reference);

  Flux<CashAccount> findAll(int limit, int offset);

  Mono<CashAccount> save(CashAccount account);
}
