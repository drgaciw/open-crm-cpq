package com.opencrm.order.saga.model;

/**
 * Closed set of hold reasons (ADR-024 D-05, ADR-027 D-06).
 */
public enum SagaHoldReason {
    MISSING_SOURCE_DATA,
    EXPORT_LICENCE,
    CREDIT,
    UNMAPPED_PRODUCT,
    MISSING_PROVISIONING_DATA,
    MANUAL
}
