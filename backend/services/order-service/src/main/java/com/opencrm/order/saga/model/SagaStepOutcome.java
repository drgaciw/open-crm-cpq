package com.opencrm.order.saga.model;

/**
 * Outcome recorded in {@code orders.saga_step_log} for each step attempt or lifecycle transition.
 */
public enum SagaStepOutcome {
    DISPATCHED,
    SUCCEEDED,
    REJECTED,
    TIMED_OUT,
    RETRY_SCHEDULED,
    SKIPPED,
    COMPENSATION_STARTED,
    COMPENSATED,
    COMPENSATION_FAILED,
    PARKED,
    HELD,
    HOLD_RELEASED,
    MANUAL_RESUMED,
    MANUAL_COMPENSATION_TRIGGERED
}
