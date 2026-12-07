package com.opencrm.order.domain;

/**
 * Source kind that raised an {@link Order} (ADR-024 D-03/D-06).
 * {@link #QUOTE} is active in DRG-464; {@link #CONTRACT} is reserved in schema for future BC-07 activation events.
 */
public enum OrderSourceType {
    QUOTE,
    CONTRACT
}
