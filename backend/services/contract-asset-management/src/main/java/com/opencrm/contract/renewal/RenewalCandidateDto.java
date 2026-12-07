package com.opencrm.contract.renewal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * DTO returned by {@code GET /api/v1/contracts/renewal-candidates} (ADR-006; DRG-462 / BC-07-05).
 */
public record RenewalCandidateDto(
        UUID contractId,
        String contractNumber,
        UUID customerAccountId,
        String customerExternalId,
        LocalDate currentStartDate,
        LocalDate currentEndDate,
        LocalDate proposedRenewalStartDate,
        LocalDate proposedRenewalEndDate,
        int proposedRenewalTermMonths,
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
        Integer renewalPolicyVersion) {
}
