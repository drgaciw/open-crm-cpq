package com.opencrm.quote.lifecycle;

/**
 * Commercial lifecycle statuses. Phase A moves DRAFT to PRICED; IN_APPROVAL requires an
 * approval-routing row created through the quote-service BFF, so a fail-closed submit stays PRICED.
 */
public enum LifecycleChangeStatus {
    DRAFT,
    PRICED,
    IN_APPROVAL,
    APPROVED,
    PRESENTED,
    ACCEPTED,
    REJECTED,
    EXPIRED,
    SUPERSEDED,
    ORDERED,
    APPLIED,
    REVERTED,
    WITHDRAWN
}
