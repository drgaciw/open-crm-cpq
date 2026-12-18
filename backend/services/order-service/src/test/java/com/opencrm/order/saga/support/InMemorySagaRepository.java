package com.opencrm.order.saga.support;

import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.persistence.DuplicateSagaException;
import com.opencrm.order.saga.persistence.SagaNotFoundException;
import com.opencrm.order.saga.persistence.SagaOptimisticLockException;
import com.opencrm.order.saga.persistence.SagaRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * In-memory {@link SagaRepository} for Docker-free unit tests, enforcing unique {@code (sagaType, correlationId)},
 * optimistic locking on {@code version}, tenant-scoped lookups, and due-deadline ordering.
 */
public class InMemorySagaRepository implements SagaRepository {

    private final Map<UUID, SagaInstance> byId = new ConcurrentHashMap<>();
    private final Map<String, UUID> byTypeAndCorrelation = new ConcurrentHashMap<>();
    private final List<SagaStepLogEntry> stepLogs = new ArrayList<>();
    private final Map<UUID, List<BufferedReply>> heldRepliesBySaga = new ConcurrentHashMap<>();

    private record BufferedReply(SagaStepReply reply, Instant receivedAt) {
    }

    @Override
    public synchronized SagaInstance insert(SagaInstance instance) {
        String key = uniqueKey(instance.sagaType(), instance.correlationId());
        if (byTypeAndCorrelation.containsKey(key)) {
            throw new DuplicateSagaException(instance.sagaType(), instance.correlationId(), null);
        }
        byTypeAndCorrelation.put(key, instance.id());
        byId.put(instance.id(), instance);
        return instance;
    }

    @Override
    public synchronized boolean insertIfAbsent(SagaInstance instance) {
        String key = uniqueKey(instance.sagaType(), instance.correlationId());
        if (byTypeAndCorrelation.containsKey(key)) {
            return false;
        }
        byTypeAndCorrelation.put(key, instance.id());
        byId.put(instance.id(), instance);
        return true;
    }

    @Override
    public synchronized SagaInstance updateWithOptimisticLock(SagaInstance instance, long expectedVersion) {
        SagaInstance existing = byId.get(instance.id());
        if (existing == null || existing.version() != expectedVersion) {
            throw new SagaOptimisticLockException(instance.id(), expectedVersion);
        }
        SagaInstance incremented = new SagaInstance(
                instance.id(),
                instance.sagaType(),
                instance.correlationId(),
                instance.quoteId(),
                instance.tenantId(),
                instance.state(),
                instance.currentStep(),
                instance.currentAttempt(),
                instance.compensationStep(),
                instance.compensationAttempt(),
                instance.completedSteps(),
                instance.compensatedSteps(),
                instance.skippedSteps(),
                expectedVersion + 1,
                instance.deadlineAt(),
                instance.remainingDeadlineMs(),
                instance.holdReason(),
                instance.preHoldState(),
                instance.payloadJson(),
                instance.lastError(),
                instance.createdAt(),
                instance.updatedAt(),
                instance.completedAt(),
                instance.retryReadyAt()
        );
        byId.put(instance.id(), incremented);
        return incremented;
    }

    @Override
    public synchronized Optional<SagaInstance> findById(UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public synchronized SagaInstance withLockedSaga(UUID id, UnaryOperator<SagaInstance> mutation) {
        // Use the same reentrant monitor as the individual writes, including drain and replay.
        return mutation.apply(findById(id).orElseThrow(() -> new SagaNotFoundException(id)));
    }

    @Override
    public synchronized Optional<SagaInstance> findByIdAndTenantId(UUID id, String tenantId) {
        return Optional.ofNullable(byId.get(id))
                .filter(s -> Objects.equals(s.tenantId(), tenantId));
    }

    @Override
    public synchronized Optional<SagaInstance> findByTypeAndCorrelationId(String sagaType, String correlationId) {
        UUID id = byTypeAndCorrelation.get(uniqueKey(sagaType, correlationId));
        return id != null ? Optional.ofNullable(byId.get(id)) : Optional.empty();
    }

    @Override
    public synchronized Optional<SagaInstance> findByQuoteIdAndTenantId(String quoteId, String tenantId) {
        return byId.values().stream()
                .filter(s -> Objects.equals(s.quoteId(), quoteId) && Objects.equals(s.tenantId(), tenantId))
                .findFirst();
    }

    @Override
    public synchronized List<SagaInstance> findByStateAndTenantId(SagaState state, String tenantId) {
        return byId.values().stream()
                .filter(s -> s.state() == state && Objects.equals(s.tenantId(), tenantId))
                .sorted(Comparator.comparing((SagaInstance sagaInstance) -> sagaInstance.createdAt()).thenComparing(sagaInstance -> sagaInstance.id()))
                .toList();
    }

    @Override
    public synchronized List<SagaInstance> findByTenant(String tenantId, SagaState stateFilter) {
        if (tenantId == null || tenantId.isBlank()) {
            return List.of();
        }
        return byId.values().stream()
                .filter(s -> Objects.equals(s.tenantId(), tenantId))
                .filter(s -> stateFilter == null || s.state() == stateFilter)
                .sorted(Comparator.comparing((SagaInstance sagaInstance) -> sagaInstance.updatedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(sagaInstance -> sagaInstance.id()))
                .toList();
    }

    @Override
    public synchronized List<SagaInstance> leaseDueSagasForSweep(Instant now, int batchSize) {
        return byId.values().stream()
                .filter(s -> s.state().isActive() && s.deadlineAt() != null && !s.deadlineAt().isAfter(now))
                .sorted(Comparator.comparing((SagaInstance sagaInstance) -> sagaInstance.deadlineAt()).thenComparing(sagaInstance -> sagaInstance.id()))
                .limit(batchSize)
                .toList();
    }

    @Override
    public synchronized List<SagaInstance> leaseDueRetriesForSweep(Instant now, int batchSize) {
        return byId.values().stream()
                .filter(s -> s.state().isActive() && s.retryReadyAt() != null && !s.retryReadyAt().isAfter(now))
                .sorted(Comparator.comparing((SagaInstance sagaInstance) -> sagaInstance.retryReadyAt()).thenComparing(sagaInstance -> sagaInstance.id()))
                .limit(batchSize)
                .toList();
    }

    @Override
    public synchronized boolean bufferHeldReply(SagaStepReply reply, Instant receivedAt) {
        List<BufferedReply> list = heldRepliesBySaga.computeIfAbsent(reply.sagaId(), _ -> new ArrayList<>());
        boolean duplicate = list.stream().anyMatch(existing ->
                existing.reply().direction() == reply.direction()
                        && existing.reply().step() == reply.step()
                        && existing.reply().attempt() == reply.attempt());
        if (duplicate) {
            return false;
        }
        list.add(new BufferedReply(reply, receivedAt));
        return true;
    }

    @Override
    public synchronized List<SagaStepReply> drainHeldReplies(UUID sagaId) {
        List<BufferedReply> removed = heldRepliesBySaga.remove(sagaId);
        if (removed == null || removed.isEmpty()) {
            return List.of();
        }
        return removed.stream()
                .sorted(Comparator.comparing((BufferedReply bufferedReply) -> bufferedReply.receivedAt()))
                .map(bufferedReply -> bufferedReply.reply())
                .toList();
    }

    @Override
    public synchronized List<SagaStepReply> findHeldReplies(UUID sagaId) {
        List<BufferedReply> list = heldRepliesBySaga.get(sagaId);
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        return list.stream()
                .sorted(Comparator.comparing((BufferedReply bufferedReply) -> bufferedReply.receivedAt()))
                .map(bufferedReply -> bufferedReply.reply())
                .toList();
    }

    @Override
    public synchronized void appendStepLog(SagaStepLogEntry entry) {
        stepLogs.add(entry);
    }

    @Override
    public synchronized List<SagaStepLogEntry> findStepLogsBySagaId(UUID sagaId) {
        return stepLogs.stream()
                .filter(e -> e.sagaId().equals(sagaId))
                .toList();
    }

    @Override
    public synchronized List<SagaStepLogEntry> findStepLogsBySagaIdAndTenantId(UUID sagaId, String tenantId) {
        return stepLogs.stream()
                .filter(e -> e.sagaId().equals(sagaId) && Objects.equals(e.tenantId(), tenantId))
                .toList();
    }

    private static String uniqueKey(String sagaType, String correlationId) {
        return sagaType + "::" + correlationId;
    }
}
