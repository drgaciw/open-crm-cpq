package com.opencrm.order.licence;

/**
 * Deterministic export licence determination status for an order (DRG-495 / BC-15-03).
 */
public enum LicenceDeterminationStatus {
    CLEAR,
    LICENCE_REQUIRED,
    CLEARED_BY_LICENCE
}
