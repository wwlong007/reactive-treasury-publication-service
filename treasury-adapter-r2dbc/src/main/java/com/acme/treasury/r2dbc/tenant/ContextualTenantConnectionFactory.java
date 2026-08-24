package com.acme.treasury.r2dbc.tenant;

import com.acme.treasury.domain.TenantId;
import io.r2dbc.spi.Batch;
import io.r2dbc.spi.Connection;
import io.r2dbc.spi.ConnectionFactory;
import io.r2dbc.spi.ConnectionFactoryMetadata;
import io.r2dbc.spi.ConnectionMetadata;
import io.r2dbc.spi.IsolationLevel;
import io.r2dbc.spi.Result;
import io.r2dbc.spi.Statement;
import io.r2dbc.spi.TransactionDefinition;
import io.r2dbc.spi.ValidationDepth;
import java.time.Duration;
import java.util.Objects;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Applies the current Reactor tenant to each database transaction. */
public final class ContextualTenantConnectionFactory implements ConnectionFactory {
  private final ConnectionFactory delegate;

  public ContextualTenantConnectionFactory(ConnectionFactory delegate) {
    this.delegate = Objects.requireNonNull(delegate);
  }

  @Override
  public Publisher<? extends Connection> create() {
    return Mono.deferContextual(
        context ->
            Mono.from(delegate.create())
                .map(
                    connection ->
                        new TenantConnection(
                            connection,
                            context.hasKey(TenantId.class) ? context.get(TenantId.class) : null)));
  }

  @Override
  public ConnectionFactoryMetadata getMetadata() {
    return delegate.getMetadata();
  }

  private static final class TenantConnection implements Connection {
    private final Connection delegate;
    private final TenantId tenant;

    private TenantConnection(Connection delegate, TenantId tenant) {
      this.delegate = delegate;
      this.tenant = tenant;
    }

    @Override
    public Publisher<Void> beginTransaction() {
      return Mono.from(delegate.beginTransaction()).then(bindTenant());
    }

    @Override
    public Publisher<Void> beginTransaction(TransactionDefinition definition) {
      return Mono.from(delegate.beginTransaction(definition)).then(bindTenant());
    }

    private Mono<Void> bindTenant() {
      if (tenant == null) {
        return Mono.error(new IllegalStateException("tenant identity is required before SQL"));
      }
      return Flux.from(
              delegate
                  .createStatement("select set_config('app.tenant_id', $1, true)")
                  .bind(0, tenant.value().toString())
                  .execute())
          .flatMap(Result::getRowsUpdated)
          .then();
    }

    @Override
    public Publisher<Void> close() {
      return delegate.close();
    }

    @Override
    public Batch createBatch() {
      return delegate.createBatch();
    }

    @Override
    public Publisher<Void> commitTransaction() {
      return delegate.commitTransaction();
    }

    @Override
    public Statement createStatement(String sql) {
      return delegate.createStatement(sql);
    }

    @Override
    public boolean isAutoCommit() {
      return delegate.isAutoCommit();
    }

    @Override
    public ConnectionMetadata getMetadata() {
      return delegate.getMetadata();
    }

    @Override
    public IsolationLevel getTransactionIsolationLevel() {
      return delegate.getTransactionIsolationLevel();
    }

    @Override
    public Publisher<Void> releaseSavepoint(String name) {
      return delegate.releaseSavepoint(name);
    }

    @Override
    public Publisher<Void> rollbackTransaction() {
      return delegate.rollbackTransaction();
    }

    @Override
    public Publisher<Void> rollbackTransactionToSavepoint(String name) {
      return delegate.rollbackTransactionToSavepoint(name);
    }

    @Override
    public Publisher<Void> createSavepoint(String name) {
      return delegate.createSavepoint(name);
    }

    @Override
    public Publisher<Void> setAutoCommit(boolean autoCommit) {
      return delegate.setAutoCommit(autoCommit);
    }

    @Override
    public Publisher<Void> setLockWaitTimeout(Duration timeout) {
      return delegate.setLockWaitTimeout(timeout);
    }

    @Override
    public Publisher<Void> setStatementTimeout(Duration timeout) {
      return delegate.setStatementTimeout(timeout);
    }

    @Override
    public Publisher<Void> setTransactionIsolationLevel(IsolationLevel isolationLevel) {
      return delegate.setTransactionIsolationLevel(isolationLevel);
    }

    @Override
    public Publisher<Boolean> validate(ValidationDepth depth) {
      return delegate.validate(depth);
    }
  }
}
