package com.opencrm.contract.renewal;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Deterministic BC-09 renewal uplift calculation result (Accepted {@code adr-renewal-uplift-basis-and-precedence.md}
 * D-01, D-02, D-04, D-05 and Factory-Live {@code DEC-006 OD-W03-2} Option A).
 */
public record RenewalUpliftDecision(
        BigDecimal priorArr,
        BigDecimal upliftedArr,
        BigDecimal resolvedUnitPrice,
        String upliftMode,
        BigDecimal upliftPercentPoints,
        String upliftBasis,
        String upliftPrecedenceLevel,
        boolean capApplied,
        boolean floorApplied,
        UUID renewalPolicyId,
        Integer renewalPolicyVersion) {
}
