package com.opencrm.contract.renewal;

/**
 * Lifecycle state of a persisted BC-07-05 renewal opportunity ledger row.
 * Only {@link #OPEN} occupies the partial unique slot on {@code (tenant_id, contract_id, current_end_date)};
 * terminal states ({@link #CLOSED}, {@link #CANCELLED}) free the key per renewal-policy-spec.md RN4.
 */
public enum RenewalOpportunityStatus {
    OPEN,
    CLOSED,
    CANCELLED
}
