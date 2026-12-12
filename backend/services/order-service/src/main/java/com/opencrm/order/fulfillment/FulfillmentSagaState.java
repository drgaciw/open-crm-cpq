package com.opencrm.order.fulfillment;

/** Lifecycle state of a per-line fulfillment orchestrator request (DRG-466 / ADR-027). */
public enum FulfillmentSagaState {
    PENDING,
    RUNNING,
    COMPENSATING,
    DELIVERED,
    COMPENSATED,
    NEEDS_ATTENTION
}
