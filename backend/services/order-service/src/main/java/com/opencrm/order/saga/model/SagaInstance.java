package com.opencrm.order.saga.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable persisted snapshot of a row in {@code orders.saga_instance}.
 */
public record SagaInstance(
        UUID id,
        String sagaType,
        String correlationId,
        String quoteId,
        String tenantId,
        SagaState state,
        Q2rSagaStep currentStep,
        int currentAttempt,
        Q2rSagaStep compensationStep,
        int compensationAttempt,
        List<Q2rSagaStep> completedSteps,
        List<Q2rSagaStep> compensatedSteps,
        List<Q2rSagaStep> skippedSteps,
        long version,
        Instant deadlineAt,
        Long remainingDeadlineMs,
        SagaHoldReason holdReason,
        SagaState preHoldState,
        String payloadJson,
        String lastError,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant retryReadyAt
) {
    public SagaInstance {
        completedSteps = completedSteps == null ? List.of() : List.copyOf(completedSteps);
        compensatedSteps = compensatedSteps == null ? List.of() : List.copyOf(compensatedSteps);
        skippedSteps = skippedSteps == null ? List.of() : List.copyOf(skippedSteps);
    }

    /** Backward-compatible 23-arg constructor defaulting {@code retryReadyAt} to {@code null}. */
    public SagaInstance(
            UUID id,
            String sagaType,
            String correlationId,
            String quoteId,
            String tenantId,
            SagaState state,
            Q2rSagaStep currentStep,
            int currentAttempt,
            Q2rSagaStep compensationStep,
            int compensationAttempt,
            List<Q2rSagaStep> completedSteps,
            List<Q2rSagaStep> compensatedSteps,
            List<Q2rSagaStep> skippedSteps,
            long version,
            Instant deadlineAt,
            Long remainingDeadlineMs,
            SagaHoldReason holdReason,
            SagaState preHoldState,
            String payloadJson,
            String lastError,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt
    ) {
        this(
                id, sagaType, correlationId, quoteId, tenantId, state, currentStep, currentAttempt,
                compensationStep, compensationAttempt, completedSteps, compensatedSteps, skippedSteps,
                version, deadlineAt, remainingDeadlineMs, holdReason, preHoldState, payloadJson,
                lastError, createdAt, updatedAt, completedAt, null
        );
    }
}
