package com.opencrm.contract.renewal;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Deterministic BC-09 renewal uplift calculation result (Accepted {@code adr-renewal-uplift-basis-and-precedence.md}
 * D-01, D-02, D-04, D-05, {@code DEC-006 OD-W03-2}, and DRG-1033 A2 5-rung per-field source attribution).
 *
 * <p>Preserves the original 11-argument constructor overload for full backward compatibility with all
 * existing callers while surfacing per-field winning sources ({@code modeSource}, {@code upliftPctSource},
 * {@code capSource}, {@code floorSource}), scale-4 normalized bounds, {@code priceAsOf}, and
 * {@code startFromScratch} distinction.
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
        Integer renewalPolicyVersion,
        String priceAsOf,
        String modeSource,
        String upliftPctSource,
        String capSource,
        String floorSource,
        BigDecimal normalizedCap,
        BigDecimal normalizedFloor,
        boolean startFromScratch) {

    /**
     * Backward-compatible 11-argument constructor preserving all existing callers.
     */
    public RenewalUpliftDecision(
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
        this(
                priorArr,
                upliftedArr,
                resolvedUnitPrice,
                upliftMode,
                upliftPercentPoints,
                upliftBasis,
                upliftPrecedenceLevel,
                capApplied,
                floorApplied,
                renewalPolicyId,
                renewalPolicyVersion,
                RenewalUpliftCalculator.PRICE_AS_OF_EFFECTIVE_DATE,
                upliftPrecedenceLevel,
                null,
                null,
                null,
                null,
                null,
                false
        );
    }
}
