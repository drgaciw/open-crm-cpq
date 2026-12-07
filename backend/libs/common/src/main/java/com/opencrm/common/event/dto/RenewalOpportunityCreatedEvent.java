package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * DRG-462 / BC-07-05. A renewal opportunity was created for an expiring contract with BC-09 uplift rules applied.
 * Topic: {@code cpq.contract.renewal-opportunity.created}.
 *
 * <p>Published-language contract only (ADR-011): carries renewal identifiers, dates, monetary totals, and BC-09 uplift
 * provenance without domain logic. Optional fields ({@code customerExternalId}, {@code upliftPercentPoints},
 * {@code renewalPolicyId}, {@code renewalPolicyVersion}) are omitted from JSON when null.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RenewalOpportunityCreatedEvent(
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
}
