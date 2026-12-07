package com.opencrm.order.domain;

/** Lifecycle state of an {@link Order} aggregate (ADR-024). */
public enum OrderState {
    SUBMITTED,
    ON_HOLD,
    DECOMPOSED,
    IN_FULFILLMENT,
    NEEDS_ATTENTION,
    FULFILLED,
    CANCELLED
}
