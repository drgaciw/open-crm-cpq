package com.opencrm.crm.deal.registration;

/**
 * Lifecycle state of a partner deal registration (DRG-498 / BC-16-03).
 */
public enum DealRegistrationStatus {
    SUBMITTED,
    CONFLICT_FLAGGED,
    APPROVED,
    REJECTED
}
