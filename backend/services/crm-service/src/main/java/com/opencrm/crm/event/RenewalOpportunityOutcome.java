package com.opencrm.crm.event;

/**
 * Outcome of processing a {@code RenewalOpportunityCreated} event inside {@code crm-service}
 * (DRG-462 / BC-07-05 Slice 3).
 */
public enum RenewalOpportunityOutcome {
    CREATED,
    DUPLICATE,
    FAILED
}
