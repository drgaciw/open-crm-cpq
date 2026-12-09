/**
 * Frontend models mirroring order-service `com.opencrm.order.saga.observability.SagaObservabilityDtos` (DRG-507 / W31.3).
 */

export type SagaState =
  | 'RUNNING'
  | 'ON_HOLD'
  | 'COMPENSATING'
  | 'COMPLETED'
  | 'COMPENSATED'
  | 'NEEDS_ATTENTION';

export type Q2rSagaStep =
  | 'CREATE_CONTRACT'
  | 'SUBMIT_ORDER'
  | 'CREATE_BILLING_SCHEDULE'
  | 'IDENTIFY_OBLIGATIONS';

export type SagaStepDirection = 'FORWARD' | 'COMPENSATION' | 'LIFECYCLE';

export type StepClass = 'COMPENSATABLE' | 'PIVOT' | 'RETRIABLE';

export const SAGA_STATES: readonly SagaState[] = [
  'RUNNING',
  'ON_HOLD',
  'COMPENSATING',
  'NEEDS_ATTENTION',
  'COMPLETED',
  'COMPENSATED',
];

export interface SagaManualActionRequest {
  reason: string;
}

export interface SagaStepLogDto {
  id: string;
  step: Q2rSagaStep | string;
  stepClass: StepClass | string;
  direction: SagaStepDirection | string;
  commandName: string | null;
  commandId: string | null;
  attempt: number;
  outcome: string;
  correlationId: string | null;
  causationId: string | null;
  errorMessage: string | null;
  actor: string | null;
  reason: string | null;
  createdAt: string;
}

export interface SagaSummaryDto {
  id: string;
  sagaType: string;
  correlationId: string;
  quoteId: string;
  tenantId: string;
  state: SagaState;
  currentStep: Q2rSagaStep | null;
  currentAttempt: number;
  compensationStep: Q2rSagaStep | null;
  compensationAttempt: number;
  completedSteps: Q2rSagaStep[];
  compensatedSteps: Q2rSagaStep[];
  skippedSteps: Q2rSagaStep[];
  holdReason: string | null;
  lastError: string | null;
  deadlineAt: string | null;
  retryReadyAt: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
  stuck: boolean;
  stuckDurationSeconds: number;
  stepLogCount: number;
}

export interface SagaDashboardResponse {
  sagas: SagaSummaryDto[];
  stuckCount: number;
  inFlightCount: number;
  compensatingCount: number;
  stuckAlertThresholdSeconds: number;
}

export interface SagaDetailDto {
  id: string;
  sagaType: string;
  correlationId: string;
  quoteId: string;
  tenantId: string;
  state: SagaState;
  currentStep: Q2rSagaStep | null;
  currentAttempt: number;
  compensationStep: Q2rSagaStep | null;
  compensationAttempt: number;
  completedSteps: Q2rSagaStep[];
  compensatedSteps: Q2rSagaStep[];
  skippedSteps: Q2rSagaStep[];
  holdReason: string | null;
  preHoldState: SagaState | null;
  lastError: string | null;
  deadlineAt: string | null;
  retryReadyAt: string | null;
  createdAt: string;
  updatedAt: string;
  completedAt: string | null;
  stuck: boolean;
  stuckDurationSeconds: number;
  stepLogs: SagaStepLogDto[];
}
