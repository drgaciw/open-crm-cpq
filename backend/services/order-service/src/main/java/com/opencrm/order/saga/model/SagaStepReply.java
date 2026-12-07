package com.opencrm.order.saga.model;

import java.util.UUID;

/**
 * Reply delivered to the Quote-to-Revenue process manager for an in-flight forward or compensation command
 * (ADR-025 D-03, ADR-026 D-03).
 */
public record SagaStepReply(
        UUID sagaId,
        String tenantId,
        Q2rSagaStep step,
        SagaStepDirection direction,
        int attempt,
        UUID commandId,
        ReplyStatus status,
        boolean retryable,
        String errorMessage,
        String causationId
) {
    public enum ReplyStatus {
        SUCCEEDED,
        REJECTED
    }

    public static SagaStepReply succeeded(
            UUID sagaId,
            String tenantId,
            Q2rSagaStep step,
            SagaStepDirection direction,
            int attempt,
            UUID commandId,
            String causationId
    ) {
        return new SagaStepReply(
                sagaId, tenantId, step, direction, attempt, commandId, ReplyStatus.SUCCEEDED, false, null, causationId);
    }

    public static SagaStepReply rejected(
            UUID sagaId,
            String tenantId,
            Q2rSagaStep step,
            SagaStepDirection direction,
            int attempt,
            UUID commandId,
            boolean retryable,
            String errorMessage,
            String causationId
    ) {
        return new SagaStepReply(
                sagaId, tenantId, step, direction, attempt, commandId, ReplyStatus.REJECTED, retryable, errorMessage, causationId);
    }
}
