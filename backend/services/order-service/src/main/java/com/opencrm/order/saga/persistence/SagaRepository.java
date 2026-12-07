package com.opencrm.order.saga.persistence;

import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepLogEntry;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence contract for {@code orders.saga_instance} and {@code orders.saga_step_log} (ADR-025 D-03/D-05).
 */
public interface SagaRepository {

    SagaInstance insert(SagaInstance instance);

    /**
     * Inserts the saga row if no row exists for {@code (saga_type, correlation_id)} without aborting the active
     * PostgreSQL transaction on conflict.
     *
     * @return {@code true} if inserted; {@code false} if a saga with the same {@code (saga_type, correlation_id)} already exists
     */
    boolean insertIfAbsent(SagaInstance instance);

    /**
     * Updates the saga row using optimistic concurrency ({@code WHERE id = ? AND version = expectedVersion}),
     * incrementing {@code version} by 1.
     *
     * @throws SagaOptimisticLockException if zero rows match
     */
    SagaInstance updateWithOptimisticLock(SagaInstance instance, long expectedVersion);

    Optional<SagaInstance> findById(UUID id);

    Optional<SagaInstance> findByIdAndTenantId(UUID id, String tenantId);

    Optional<SagaInstance> findByTypeAndCorrelationId(String sagaType, String correlationId);

    Optional<SagaInstance> findByQuoteIdAndTenantId(String quoteId, String tenantId);

    List<SagaInstance> findByStateAndTenantId(SagaState state, String tenantId);

    /**
     * Leases up to {@code batchSize} active sagas whose deadline is due at or before {@code now}
     * using {@code FOR UPDATE SKIP LOCKED}. Must be called inside an active database transaction.
     */
    List<SagaInstance> leaseDueSagasForSweep(Instant now, int batchSize);

    void appendStepLog(SagaStepLogEntry entry);

    List<SagaStepLogEntry> findStepLogsBySagaId(UUID sagaId);

    List<SagaStepLogEntry> findStepLogsBySagaIdAndTenantId(UUID sagaId, String tenantId);
}
