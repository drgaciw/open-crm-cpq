package com.opencrm.order.saga.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only audit/history row persisted in {@code orders.saga_step_log}.
 */
public record SagaStepLogEntry(
        UUID id,
        UUID sagaId,
        String tenantId,
        Q2rSagaStep step,
        StepClass stepClass,
        SagaStepDirection direction,
        String commandName,
        UUID commandId,
        int attempt,
        SagaStepOutcome outcome,
        String correlationId,
        String causationId,
        String errorMessage,
        String actor,
        String reason,
        Instant createdAt
) {
}
