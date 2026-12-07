package com.opencrm.order.saga.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable forward or compensation command intent dispatched through {@code SagaCommandPort}
 * inside the same database transaction as the {@code orders.saga_instance} and {@code orders.saga_step_log} write.
 */
public record SagaCommand(
        UUID commandId,
        UUID sagaId,
        String sagaType,
        String correlationId,
        String causationId,
        String tenantId,
        Q2rSagaStep step,
        SagaStepDirection direction,
        String commandName,
        int attempt,
        Instant deadlineAt,
        String payloadJson
) {
}
