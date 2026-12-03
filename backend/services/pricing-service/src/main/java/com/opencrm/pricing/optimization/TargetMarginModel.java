package com.opencrm.pricing.optimization;

import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.guidance.GuidanceBandDto;
import com.opencrm.pricing.guidance.GuidanceBandResolution;
import com.opencrm.pricing.guidance.GuidanceBandScope;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.waterfall.WaterfallStepType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The advisory model: a deterministic rule, not a trained or generative model. Same inputs, same advice.
 *
 * <p>A guidance band is a range of margin fractions, so the price at margin {@code m} is {@code cost / (1 - m)}. The
 * floor price is rounded up and the ceiling price down to the currency's minor units, so a price between them is inside
 * the band. The recommendation is the price at the target margin (rounded up), not above list unless the floor price
 * itself is, and always inside the range.
 *
 * <p><b>Confidence</b> starts at 0.40 and adds: 0.20 when the band is specific to the product; 0.15 when the cost rows
 * are less than three months old; 0.15 when the current price is already inside the range. It ranks how well supported
 * the advice is. It is not a probability of winning or of anything else.
 *
 * <p>Change {@link #VERSION} whenever any of the above changes.
 */
final class TargetMarginModel {

    static final String VERSION = "target-margin-v1";

    static final String NO_GUIDANCE_BAND = "NO_GUIDANCE_BAND";
    static final String COST_NOT_POSITIVE = "COST_NOT_POSITIVE";
    /** No price in the currency's minor units lies inside the band. */
    static final String BAND_UNREACHABLE = "BAND_UNREACHABLE";

    static final String FACTOR_PRODUCT_BAND = "PRODUCT_SPECIFIC_BAND";
    static final String FACTOR_RECENT_COST = "RECENT_COST";
    static final String FACTOR_CURRENT_IN_RANGE = "CURRENT_PRICE_IN_RANGE";

    private static final BigDecimal BASE_CONFIDENCE = new BigDecimal("0.40");
    private static final BigDecimal PRODUCT_BAND_WEIGHT = new BigDecimal("0.20");
    private static final BigDecimal RECENT_COST_WEIGHT = new BigDecimal("0.15");
    private static final BigDecimal IN_RANGE_WEIGHT = new BigDecimal("0.15");
    private static final Period RECENT_COST_AGE = Period.ofMonths(3);

    private TargetMarginModel() {
    }

    /** Either advice, or the reason there is none. Exactly one is set. */
    record Outcome(PriceRecommendation recommendation, String noRecommendationReason) {

        static Outcome none(String reason) {
            return new Outcome(null, reason);
        }
    }

    /**
     * @param cost  the usable cost basis; empty when missing or stale
     * @param today judges how recent the cost is
     */
    static Outcome recommend(BigDecimal listUnitPrice, BigDecimal currentUnitPrice, String currency,
                             Optional<UnitCost> cost, GuidanceBandResolution guidance, LocalDate today) {
        if (!guidance.found()) {
            return Outcome.none(NO_GUIDANCE_BAND);
        }
        if (cost.isEmpty()) {
            return Outcome.none(CostBasisMarginEvaluator.COST_MISSING);
        }
        UnitCost unitCost = cost.get();
        if (!currency.equalsIgnoreCase(unitCost.currency())) {
            return Outcome.none(CostBasisMarginEvaluator.COST_CURRENCY_MISMATCH);
        }
        if (unitCost.unitCost().signum() <= 0) {
            return Outcome.none(COST_NOT_POSITIVE);
        }
        GuidanceBandDto band = guidance.band();
        int digits = CurrencyRounding.fractionDigitsOf(currency);
        BigDecimal floor = priceAt(unitCost.unitCost(), band.getFloorPct(), digits, RoundingMode.CEILING);
        BigDecimal ceiling = priceAt(unitCost.unitCost(), band.getCeilingPct(), digits, RoundingMode.FLOOR);
        if (floor == null || (ceiling != null && floor.compareTo(ceiling) > 0)) {
            return Outcome.none(BAND_UNREACHABLE);
        }

        BigDecimal listCap = listUnitPrice.setScale(digits, RoundingMode.FLOOR).max(floor);
        BigDecimal target = priceAt(unitCost.unitCost(), band.getTargetPct(), digits, RoundingMode.CEILING);
        BigDecimal recommended = (target == null ? listCap : target.min(listCap)).max(floor);
        if (ceiling != null) {
            recommended = recommended.min(ceiling);
        }

        List<String> factors = new ArrayList<>();
        BigDecimal confidence = BASE_CONFIDENCE;
        if (guidance.matchedScope() == GuidanceBandScope.PRODUCT) {
            factors.add(FACTOR_PRODUCT_BAND);
            confidence = confidence.add(PRODUCT_BAND_WEIGHT);
        }
        if (today.isBefore(unitCost.effectiveFrom().plus(RECENT_COST_AGE))) {
            factors.add(FACTOR_RECENT_COST);
            confidence = confidence.add(RECENT_COST_WEIGHT);
        }
        if (currentUnitPrice.compareTo(floor) >= 0 && (ceiling == null || currentUnitPrice.compareTo(ceiling) <= 0)) {
            factors.add(FACTOR_CURRENT_IN_RANGE);
            confidence = confidence.add(IN_RANGE_WEIGHT);
        }

        PriceElement element = new PriceElement(ProcedureStageType.MARGIN_GUIDANCE, WaterfallStepType.NET_PRICE,
                "Advisory recommended unit price", recommended.subtract(currentUnitPrice), recommended, VERSION,
                "Target margin advice", true);
        PriceRecommendation.Trace trace = new PriceRecommendation.Trace(VERSION, band.getId(),
                band.getBandSetVersion(), guidance.matchedScope(), band.getFloorPct(), band.getTargetPct(),
                band.getCeilingPct(), unitCost.effectiveFrom(), unitCost.version(), List.copyOf(factors));
        return new Outcome(new PriceRecommendation(element, confidence,
                new PriceRecommendation.PriceRange(floor, ceiling), trace), null);
    }

    /** Null at a margin of 100%, which no finite price reaches. */
    private static BigDecimal priceAt(BigDecimal cost, BigDecimal margin, int digits, RoundingMode mode) {
        BigDecimal costShare = BigDecimal.ONE.subtract(margin);
        return costShare.signum() <= 0 ? null : cost.divide(costShare, digits, mode);
    }
}
