package com.opencrm.order.domain;

/** Reason an {@link Order} is placed {@link OrderState#ON_HOLD} (ADR-024 D-04/D-05, ADR-027 D-06). */
public enum OrderHoldReason {
    MISSING_SOURCE_DATA,
    EXPORT_LICENCE,
    UNMAPPED_PRODUCT
}
