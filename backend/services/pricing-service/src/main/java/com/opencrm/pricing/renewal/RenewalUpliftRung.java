package com.opencrm.pricing.renewal;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One unmerged precedence rung. Null fields are unset and fall through.
 * On {@link RenewalUpliftRungKind#RULES} only {@code upliftPercentPoints}, {@code sourceId},
 * and {@code retentionMarker} are read. The rules rung does not supply mode, basis, cap, floor,
 * price-as-of, override unit amount, or price lock date.
 */
public record RenewalUpliftRung(
        RenewalUpliftRungKind kind,
        String sourceId,
        RenewalUpliftMode mode,
        RenewalUpliftBasis basis,
        BigDecimal upliftPercentPoints,
        BigDecimal maxIncreasePct,
        Boolean notAboveList,
        Boolean notBelowExitNet,
        BigDecimal minIncreasePct,
        BigDecimal minUnitAmount,
        RenewalPriceAsOf priceAsOf,
        String retentionMarker,
        BigDecimal overrideUnitAmount,
        LocalDate priceLockUntil,
        LocalDate effectiveFrom,
        LocalDate effectiveTo) {

    public RenewalUpliftRung(
            RenewalUpliftRungKind kind,
            String sourceId,
            RenewalUpliftMode mode,
            RenewalUpliftBasis basis,
            BigDecimal upliftPercentPoints,
            BigDecimal maxIncreasePct,
            Boolean notAboveList,
            Boolean notBelowExitNet,
            BigDecimal minIncreasePct,
            BigDecimal minUnitAmount,
            RenewalPriceAsOf priceAsOf,
            String retentionMarker) {
        this(kind, sourceId, mode, basis, upliftPercentPoints, maxIncreasePct,
                notAboveList, notBelowExitNet, minIncreasePct, minUnitAmount, priceAsOf, retentionMarker,
                null, null, null, null);
    }
}
