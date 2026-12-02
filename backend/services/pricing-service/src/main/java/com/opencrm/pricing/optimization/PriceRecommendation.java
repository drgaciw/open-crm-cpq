package com.opencrm.pricing.optimization;

import com.opencrm.pricing.guidance.GuidanceBandScope;
import com.opencrm.pricing.procedure.PriceElement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Advice for one line. Never authoritative: nothing reads it back into pricing or policy.
 *
 * @param element    the recommended unit price as a {@link PriceElement} flagged advisory. Its {@code amount} is the
 *                   difference from the line's current unit price and its {@code ruleId} is the model version.
 * @param confidence a heuristic score from 0.40 to 0.90, not a calibrated probability; see
 *                   {@link TargetMarginModel}
 * @param range      the guidance band expressed as unit prices
 */
public record PriceRecommendation(PriceElement element, BigDecimal confidence, PriceRange range, Trace trace) {

    /** @param ceilingPrice null when the band's ceiling margin is 100%, which no finite price reaches */
    public record PriceRange(BigDecimal floorPrice, BigDecimal ceilingPrice) {
    }

    /** What produced the advice. Carries no unit cost. */
    public record Trace(
            String modelVersion,
            Long guidanceBandId,
            String bandSetVersion,
            GuidanceBandScope matchedScope,
            BigDecimal floorPct,
            BigDecimal targetPct,
            BigDecimal ceilingPct,
            LocalDate costEffectiveFrom,
            long costVersion,
            List<String> confidenceFactors) {
    }
}
