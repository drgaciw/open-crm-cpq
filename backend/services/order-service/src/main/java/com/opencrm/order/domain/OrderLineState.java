package com.opencrm.order.domain;

/** Lifecycle state of an {@link OrderLine} (ADR-024). */
public enum OrderLineState {
    PENDING,
    DISPATCHED,
    DELIVERED,
    FAILED,
    COMPENSATED,
    CANCELLED
}
