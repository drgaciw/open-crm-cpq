package com.opencrm.order.saga.model;

/**
 * ADR-027 D-01: compensation classification required on every saga step.
 */
public enum StepClass {
    /** Has an undo command that restores prior business state on pre-pivot failure/timeout. */
    COMPENSATABLE,
    /** Point of commitment: retried until success or deadline, then parked in NEEDS_ATTENTION with no auto-rollback. */
    PIVOT,
    /** Post-pivot idempotent step: retried until success or deadline, then parked in NEEDS_ATTENTION. */
    RETRIABLE
}
