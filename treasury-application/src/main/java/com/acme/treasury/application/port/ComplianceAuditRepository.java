package com.acme.treasury.application.port;

import com.acme.treasury.domain.ComplianceAudit;
import java.util.UUID;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ComplianceAuditRepository {
  Mono<ComplianceAudit> insert(ComplianceAudit audit);

  Mono<ComplianceAudit> findByOperationId(UUID operationId);

  Flux<ComplianceAudit> findByAggregate(UUID aggregateId, int limit);

  Flux<ComplianceAudit> findAll(int limit, int offset);
}
