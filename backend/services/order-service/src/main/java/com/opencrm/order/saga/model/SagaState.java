package com.opencrm.order.saga.model;

/**
 * Lifecycle states of a persisted Quote-to-Revenue saga instance (ADR-024 D-05, ADR-025 D-03, ADR-027 D-04/D-06).
 */
public enum SagaState {
    RUNNING,
    ON_HOLD,
    COMPENSATING,
    COMPLETED,
    COMPENSATED,
    NEEDS_ATTENTION;

    public boolean isTerminal() {
        return this == COMPLETED || this == COMPENSATED;
    }

    public boolean isActive() {
        return this == RUNNING || this == COMPENSATING;
    }
}
