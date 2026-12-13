package com.opencrm.order.saga.persistence;

import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.SagaStepReply;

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
     * Lists sagas belonging strictly to {@code tenantId}, optionally filtered by {@code stateFilter}, ordered
     * newest-updated first ({@code updated_at DESC, id ASC}) for observability dashboards (DRG-507).
     */
    List<SagaInstance> findByTenant(String tenantId, SagaState stateFilter);

    /**
     * Leases up to {@code batchSize} active sagas whose deadline is due at or before {@code now}
     * using {@code FOR UPDATE SKIP LOCKED}. Must be called inside an active database transaction.
     */
    List<SagaInstance> leaseDueSagasForSweep(Instant now, int batchSize);

    /**
     * Leases up to {@code batchSize} active sagas whose scheduled retry backoff ({@code retry_ready_at}) is due at or
     * before {@code now} using {@code FOR UPDATE SKIP LOCKED}. Must be called inside an active database transaction.
     */
    List<SagaInstance> leaseDueRetriesForSweep(Instant now, int batchSize);

    /**
     * Durably buffers a participant reply received while the saga is {@code ON_HOLD} so {@code releaseHold} can apply
     * completed participant work instead of dropping it (DRG-1018). Idempotent on {@code (sagaId, direction, step, attempt)}.
     *
     * @return {@code true} if newly buffered; {@code false} if an entry for the same reply key was already buffered
     */
    boolean bufferHeldReply(SagaStepReply reply, Instant receivedAt);

    /**
     * Atomically loads and removes all buffered held replies for {@code sagaId} ordered by {@code (receivedAt, id)}.
     */
    List<SagaStepReply> drainHeldReplies(UUID sagaId);

    /** Read-only inspection of buffered held replies for {@code sagaId} ordered by {@code (receivedAt, id)}. */
    List<SagaStepReply> findHeldReplies(UUID sagaId);

    void appendStepLog(SagaStepLogEntry entry);

    /** Correlate with a durable dispatch before reserving a reply slot, even on hold. */
    default boolean hasDispatch(SagaStepReply reply, String tenantId) {
        return findStepLogsBySagaIdAndTenantId(reply.sagaId(), tenantId).stream().anyMatch(entry ->
                entry.outcome() == SagaStepOutcome.DISPATCHED && entry.step() == reply.step()
                && entry.direction() == reply.direction() && entry.attempt() == reply.attempt()
                && entry.commandId() != null && entry.commandId().equals(reply.commandId()));
    }

    List<SagaStepLogEntry> findStepLogsBySagaId(UUID sagaId);

    List<SagaStepLogEntry> findStepLogsBySagaIdAndTenantId(UUID sagaId, String tenantId);

    /** Convenience tenant-scoped step log query for saga observability (DRG-507). */
    default List<SagaStepLogEntry> findStepLogs(UUID sagaId, String tenantId) {
        return findStepLogsBySagaIdAndTenantId(sagaId, tenantId);
    }
}
