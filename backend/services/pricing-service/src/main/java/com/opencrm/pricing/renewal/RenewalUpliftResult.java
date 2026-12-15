package com.opencrm.pricing.renewal;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Pure computation result. Nothing here is stored. The fields are the inputs a later audit row needs:
 * basis, price-as-of, cap, floor, and the rule or policy id that supplied the percent (or the mode, when no percent was merged).
 */
public record RenewalUpliftResult(
        RenewalUpliftResolution resolution,
        FieldSource<RenewalUpliftMode> mode,
        FieldSource<RenewalUpliftBasis> basis,
        FieldSource<BigDecimal> percentPoints,
        BigDecimal exitNet,
        BigDecimal basisAmount,
        FieldSource<RenewalPriceAsOf> priceAsOf,
        LocalDate priceAsOfDate,
        String priceBookVersionId,
        BigDecimal listUnitAtPriceAsOf,
        FieldSource<BigDecimal> maxIncreasePct,
        FieldSource<Boolean> notAboveList,
        FieldSource<Boolean> notBelowExitNet,
        FieldSource<BigDecimal> minIncreasePct,
        FieldSource<BigDecimal> minUnitAmount,
        MonetaryBound capBound,
        MonetaryBound floorBound,
        MonetaryBound capApplied,
        MonetaryBound floorApplied,
        BigDecimal unitPrice,
        BigDecimal extendedAmount,
        Integer flatPeriodCount,
        String appliedRuleOrPolicyId,
        String clauseId,
        boolean rulesSuppliedPercent,
        String explanationCode,
        String retentionMarker,
        String currency,
        BigDecimal quantity,
        Integer termMonths,
        FieldSource<BigDecimal> overrideUnitAmount,
        FieldSource<LocalDate> priceLockUntil,
        boolean priceLocked,
        boolean upliftAlreadyApplied,
        boolean startFromScratch) {

    public RenewalUpliftResult(
            RenewalUpliftResolution resolution,
            FieldSource<RenewalUpliftMode> mode,
            FieldSource<RenewalUpliftBasis> basis,
            FieldSource<BigDecimal> percentPoints,
            BigDecimal exitNet,
            BigDecimal basisAmount,
            FieldSource<RenewalPriceAsOf> priceAsOf,
            LocalDate priceAsOfDate,
            String priceBookVersionId,
            BigDecimal listUnitAtPriceAsOf,
            FieldSource<BigDecimal> maxIncreasePct,
            FieldSource<Boolean> notAboveList,
            FieldSource<Boolean> notBelowExitNet,
            FieldSource<BigDecimal> minIncreasePct,
            FieldSource<BigDecimal> minUnitAmount,
            MonetaryBound capBound,
            MonetaryBound floorBound,
            MonetaryBound capApplied,
            MonetaryBound floorApplied,
            BigDecimal unitPrice,
            BigDecimal extendedAmount,
            Integer flatPeriodCount,
            String appliedRuleOrPolicyId,
            String clauseId,
            boolean rulesSuppliedPercent,
            String explanationCode,
            String retentionMarker,
            String currency,
            BigDecimal quantity,
            Integer termMonths) {
        this(resolution, mode, basis, percentPoints, exitNet, basisAmount, priceAsOf, priceAsOfDate,
                priceBookVersionId, listUnitAtPriceAsOf, maxIncreasePct, notAboveList, notBelowExitNet,
                minIncreasePct, minUnitAmount, capBound, floorBound, capApplied, floorApplied, unitPrice,
                extendedAmount, flatPeriodCount, appliedRuleOrPolicyId, clauseId, rulesSuppliedPercent,
                explanationCode, retentionMarker, currency, quantity, termMonths,
                null, null, false, false, false);
    }
}
