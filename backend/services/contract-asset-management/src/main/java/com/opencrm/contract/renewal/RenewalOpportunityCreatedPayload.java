package com.opencrm.contract.renewal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Local payload record matching the canonical {@code RenewalOpportunityCreated} v1 wire contract
 * ({@code cpq.contract.renewal-opportunity.created}, DRG-462 / BC-07-05).
 *
 * <p>Wave 04 binds {@link RenewalOpportunityEventPort} to {@code OutboxEventPublisher} with
 * {@code EventContractRegistry.RENEWAL_OPPORTUNITY_CREATED_V1} without refactoring domain callers.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RenewalOpportunityCreatedPayload(
        String renewalOpportunityId,
        String contractId,
        String contractNumber,
        String tenantId,
        String customerAccountId,
        String customerExternalId,
        LocalDate currentEndDate,
        LocalDate renewalStartDate,
        LocalDate renewalEndDate,
        Integer renewalTermMonths,
        String currencyCode,
        BigDecimal priorArr,
        BigDecimal upliftedArr,
        String upliftMode,
        BigDecimal upliftPercentPoints,
        String upliftBasis,
        String upliftPrecedenceLevel,
        Boolean capApplied,
        Boolean floorApplied,
        String renewalPolicyId,
        Integer renewalPolicyVersion,
        String createdBy,
        Instant createdAt) {

    public static final String TOPIC = "cpq.contract.renewal-opportunity.created";
    public static final String EVENT_TYPE = "RenewalOpportunityCreated";
    public static final int EVENT_VERSION = 1;

    public static RenewalOpportunityCreatedPayload from(RenewalOpportunity opportunity) {
        return new RenewalOpportunityCreatedPayload(
                opportunity.getId().toString(),
                opportunity.getContractId().toString(),
                opportunity.getContractNumber(),
                opportunity.getTenantId().toString(),
                opportunity.getCustomerAccountId().toString(),
                opportunity.getCustomerExternalId(),
                opportunity.getCurrentEndDate(),
                opportunity.getRenewalStartDate(),
                opportunity.getRenewalEndDate(),
                opportunity.getRenewalTermMonths(),
                opportunity.getCurrencyCode(),
                opportunity.getPriorArr(),
                opportunity.getUpliftedArr(),
                opportunity.getUpliftMode(),
                opportunity.getUpliftPercentPoints(),
                opportunity.getUpliftBasis(),
                opportunity.getUpliftPrecedenceLevel(),
                opportunity.isCapApplied(),
                opportunity.isFloorApplied(),
                opportunity.getRenewalPolicyId() == null ? null : opportunity.getRenewalPolicyId().toString(),
                opportunity.getRenewalPolicyVersion(),
                opportunity.getCreatedBy(),
                opportunity.getCreatedAt());
    }
}
