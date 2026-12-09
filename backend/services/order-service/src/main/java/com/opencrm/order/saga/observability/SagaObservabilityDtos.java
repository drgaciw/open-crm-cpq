package com.opencrm.order.saga.observability;

import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.StepClass;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Request and response DTOs for the DRG-507 ({@code SAGA-03}) saga observability dashboard API.
 */
public final class SagaObservabilityDtos {

    private SagaObservabilityDtos() {
    }

    public record SagaManualActionRequest(String reason) {
    }

    public record SagaDashboardResponse(
            List<SagaSummaryDto> sagas,
            long stuckCount,
            long inFlightCount,
            long compensatingCount,
            long stuckAlertThresholdSeconds
    ) {
        public SagaDashboardResponse {
            sagas = sagas == null ? List.of() : List.copyOf(sagas);
        }
    }

    public record SagaSummaryDto(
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
            SagaHoldReason holdReason,
            String lastError,
            Instant deadlineAt,
            Instant retryReadyAt,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt,
            boolean stuck,
            long stuckDurationSeconds,
            int stepLogCount
    ) {
    }

    public record SagaDetailDto(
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
            SagaHoldReason holdReason,
            SagaState preHoldState,
            String lastError,
            Instant deadlineAt,
            Instant retryReadyAt,
            Instant createdAt,
            Instant updatedAt,
            Instant completedAt,
            boolean stuck,
            long stuckDurationSeconds,
            List<SagaStepLogDto> stepLogs
    ) {
        public SagaDetailDto {
            stepLogs = stepLogs == null ? List.of() : List.copyOf(stepLogs);
        }
    }

    public record SagaStepLogDto(
            UUID id,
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
}
