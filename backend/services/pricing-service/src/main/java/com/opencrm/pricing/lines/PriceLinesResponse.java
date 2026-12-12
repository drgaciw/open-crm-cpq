package com.opencrm.pricing.lines;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.opencrm.pricing.pooling.PoolEvidence;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.waterfall.PricingWaterfallStep;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Priced lines of a configuration. */
public record PriceLinesResponse(
        String pricingId,
        String configurationHash,
        String customerExternalId,
        String quoteExternalId,
        int durationInMonths,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate pricingDate,
        Instant pricedAt,
        List<Line> lines,
        Money total,
        String approvalState,
        List<String> explanationCodes) {

    /** An amount rounded to the currency's minor units. */
    public record Money(BigDecimal amount, String currency) {
    }

    /**
     * @param steps         for a flat line, list price (extended by quantity), discount, surcharge, any further rule
     *                      adjustment, and net price, which together reconcile to the unrounded final price. For a
     *                      ramp line, the recorded period steps.
     * @param finalPrice    for a flat line, the line's net price; for a ramp line, the first period's monthly net
     * @param pricedPeriods ramp periods, null on a flat line
     */
    public record Line(
            int lineIndex,
            String productExternalId,
            int quantity,
            List<PricingWaterfallStep> steps,
            Money finalPrice,
            List<PricedPeriod> pricedPeriods,
            @JsonInclude(JsonInclude.Include.NON_NULL) PoolEvidence pool) {
    }
}
