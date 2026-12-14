package com.opencrm.order.saga.support;

import com.opencrm.common.event.EventCorrelation;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaCommand;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.port.SagaCommandPort;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reusable fault-injection and recording {@link SagaCommandPort} seam (DRG-505 / DRG-506 §8 aligned).
 *
 * <p>Records every dispatched command alongside the active {@link EventCorrelation} context on the calling thread,
 * tracks simulated downstream side effects per {@code (tenantId, quoteId, step)} so tests can assert idempotent no-op
 * compensation and zero orphaned resources, and supports injecting faults per step.
 */
public class FaultInjectingSagaCommandPort implements SagaCommandPort {

    public record RecordedDispatch(
            SagaCommand command,
            EventCorrelation.Context activeCorrelation
    ) {
    }

    private final List<RecordedDispatch> dispatches = Collections.synchronizedList(new ArrayList<>());
    private final Set<String> activeEffects = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> noOpCompensations = new ConcurrentHashMap<>();

    @Override
    public void dispatch(SagaCommand command) {
        EventCorrelation.Context correlation = EventCorrelation.current().orElse(null);
        dispatches.add(new RecordedDispatch(command, correlation));
    }

    /** Records that the forward business effect was applied in the simulated target context. */
    public void applyForwardEffect(SagaCommand command) {
        activeEffects.add(effectKey(command.tenantId(), command.correlationId(), command.step()));
    }

    /**
     * Applies an idempotent compensation against the simulated target context (ADR-027 D-01):
     * succeeds as a no-op if the forward effect never applied or was already undone.
     */
    public void applyCompensationEffect(SagaCommand command) {
        String key = effectKey(command.tenantId(), command.correlationId(), command.step());
        if (!activeEffects.remove(key)) {
            noOpCompensations.merge(key, 1, (left, right) -> Integer.sum(left, right));
        }
    }

    public boolean hasActiveEffect(String tenantId, String quoteId, Q2rSagaStep step) {
        return activeEffects.contains(effectKey(tenantId, quoteId, step));
    }

    public int noOpCompensationCount(String tenantId, String quoteId, Q2rSagaStep step) {
        return noOpCompensations.getOrDefault(effectKey(tenantId, quoteId, step), 0);
    }

    public List<RecordedDispatch> dispatches() {
        synchronized (dispatches) {
            return List.copyOf(dispatches);
        }
    }

    public List<SagaCommand> commandsForSaga(UUID sagaId) {
        synchronized (dispatches) {
            return dispatches.stream()
                    .map(recordedDispatch -> recordedDispatch.command())
                    .filter(c -> c.sagaId().equals(sagaId))
                    .toList();
        }
    }

    public List<SagaCommand> forwardCommandsForSaga(UUID sagaId) {
        return commandsForSaga(sagaId).stream()
                .filter(c -> c.direction() == SagaStepDirection.FORWARD)
                .toList();
    }

    public List<SagaCommand> compensationCommandsForSaga(UUID sagaId) {
        return commandsForSaga(sagaId).stream()
                .filter(c -> c.direction() == SagaStepDirection.COMPENSATION)
                .toList();
    }

    public SagaCommand latestCommand(UUID sagaId) {
        List<SagaCommand> list = commandsForSaga(sagaId);
        if (list.isEmpty()) {
            throw new IllegalStateException("No commands dispatched for saga " + sagaId);
        }
        return list.get(list.size() - 1);
    }

    public void clear() {
        dispatches.clear();
        activeEffects.clear();
        noOpCompensations.clear();
    }

    private static String effectKey(String tenantId, String quoteId, Q2rSagaStep step) {
        return (tenantId != null ? tenantId : "<null>") + "|" + quoteId + "|" + step.name();
    }
}
