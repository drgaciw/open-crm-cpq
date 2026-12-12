package com.opencrm.pricing.waterfall;

import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;

import java.math.BigDecimal;
import java.util.List;

/**
 * The account's negotiated unit price that a line was priced from, its record ID, and its DRG-1027
 * application mode ({@code FINAL} vs explicit {@code BASE} with permitted downstream adjustments).
 */
public record ContractedUnitPrice(
        BigDecimal unitPrice,
        String contractedPriceId,
        ContractedPriceApplicationMode applicationMode,
        List<String> allowedAdjustments) {

    public ContractedUnitPrice {
        allowedAdjustments = allowedAdjustments == null ? List.of() : List.copyOf(allowedAdjustments);
    }

    /** Backward-compatible 2-arg constructor preserving legacy callers/traces. */
    public ContractedUnitPrice(BigDecimal unitPrice, String contractedPriceId) {
        this(unitPrice, contractedPriceId, null, List.of());
    }

    public static ContractedUnitPrice ofFinal(BigDecimal unitPrice, String contractedPriceId) {
        return new ContractedUnitPrice(unitPrice, contractedPriceId, ContractedPriceApplicationMode.FINAL, List.of());
    }

    public static ContractedUnitPrice ofBase(BigDecimal unitPrice, String contractedPriceId, List<String> allowedAdjustments) {
        return new ContractedUnitPrice(unitPrice, contractedPriceId, ContractedPriceApplicationMode.BASE, allowedAdjustments);
    }
}
