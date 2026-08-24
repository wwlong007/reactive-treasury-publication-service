package com.acme.treasury.application;

import com.acme.treasury.application.port.PaymentInstructionRepository;
import com.acme.treasury.application.port.TenantContext;
import com.acme.treasury.domain.PaymentInstruction;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Public application facade; recovery protocol details remain behind this stable API. */
@Service
public class PaymentService {
  private final PaymentOperationCoordinator coordinator;
  private final PaymentInstructionRepository payments;
  private final TenantContext tenants;

  public PaymentService(
      PaymentOperationCoordinator coordinator,
      PaymentInstructionRepository payments,
      TenantContext tenants) {
    this.coordinator = coordinator;
    this.payments = payments;
    this.tenants = tenants;
  }

  public Mono<PaymentInstruction> create(PaymentCommands.Create command) {
    return coordinator.create(command);
  }

  public Mono<PaymentInstruction> decide(PaymentCommands.Decide command) {
    return coordinator.decide(command);
  }

  @Transactional(readOnly = true)
  public Mono<PaymentInstruction> get(UUID id) {
    return tenants.currentTenant().then(payments.findById(id));
  }

  @Transactional(readOnly = true)
  public Flux<PaymentInstruction> list(int limit, int offset) {
    return tenants.currentTenant().thenMany(payments.findAll(limit, offset));
  }
}
