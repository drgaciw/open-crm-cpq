package com.opencrm.contract.renewal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * DTO returned by {@code POST /api/v1/contracts/{contractId}/renewal-opportunity} (ADR-006; DRG-462 / BC-07-05).
 * {@code created} is {@code true} when newly persisted and {@code false} on idempotent repeat calls
 * ({@code DEC-006 OD-W03-3(b)} Option A).
 */
public record RenewalOpportunityDto(
        UUID id,
        UUID contractId,
        String contractNumber,
        UUID customerAccountId,
        String customerExternalId,
        LocalDate currentEndDate,
        LocalDate renewalStartDate,
        LocalDate renewalEndDate,
        int renewalTermMonths,
        String currencyCode,
        BigDecimal priorArr,
        BigDecimal upliftedArr,
        String upliftMode,
        BigDecimal upliftPercentPoints,
        String upliftBasis,
        String upliftPrecedenceLevel,
        boolean capApplied,
        boolean floorApplied,
        UUID renewalPolicyId,
        Integer renewalPolicyVersion,
        RenewalOpportunityStatus status,
        boolean created,
        Instant createdAt,
        String createdBy) {

    public static RenewalOpportunityDto from(RenewalOpportunity entity, boolean created) {
        return new RenewalOpportunityDto(
                entity.getId(),
                entity.getContractId(),
                entity.getContractNumber(),
                entity.getCustomerAccountId(),
                entity.getCustomerExternalId(),
                entity.getCurrentEndDate(),
                entity.getRenewalStartDate(),
                entity.getRenewalEndDate(),
                entity.getRenewalTermMonths(),
                entity.getCurrencyCode(),
                entity.getPriorArr(),
                entity.getUpliftedArr(),
                entity.getUpliftMode(),
                entity.getUpliftPercentPoints(),
                entity.getUpliftBasis(),
                entity.getUpliftPrecedenceLevel(),
                entity.isCapApplied(),
                entity.isFloorApplied(),
                entity.getRenewalPolicyId(),
                entity.getRenewalPolicyVersion(),
                entity.getStatus(),
                created,
                entity.getCreatedAt(),
                entity.getCreatedBy());
    }
}
