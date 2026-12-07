package com.opencrm.contract.renewal;

/**
 * Local publication port for {@code RenewalOpportunityCreated} (DRG-462 Slice 2).
 * Invoked inside {@link RenewalOpportunityService#createRenewalOpportunity}'s transaction ONLY when a new
 * renewal opportunity is created ({@code created == true}). Wave 04 binds this port to {@code OutboxEventPublisher}.
 */
public interface RenewalOpportunityEventPort {

    void publishCreated(RenewalOpportunityCreatedPayload payload);
}
