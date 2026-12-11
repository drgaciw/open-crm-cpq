package com.opencrm.order.audit;

/** Delivery lifecycle milestones recorded in {@code orders.delivery_audit_entries} (DRG-468 / ADR-024). */
public enum DeliveryMilestone {
    DISPATCHED,
    PNR_CROSSED,
    DELIVERED,
    FAILED,
    COMPENSATED,
    CHANGE_ORDER_CREATED,
    IN_FLIGHT_REVISED,
    ORDER_FULFILLED
}
