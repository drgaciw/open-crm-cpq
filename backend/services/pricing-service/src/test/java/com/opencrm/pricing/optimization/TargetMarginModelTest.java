package com.opencrm.pricing.optimization;

import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.guidance.GuidanceBandDto;
import com.opencrm.pricing.guidance.GuidanceBandResolution;
import com.opencrm.pricing.guidance.GuidanceBandScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@DisplayName("DRG-440 target margin model")
class TargetMarginModelTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    @Test
    void recommendsTheTargetMarginPriceFlaggedAdvisoryWithTheModelVersion() {
        TargetMarginModel.Outcome outcome = recommend("100", "90", cost("40"), band("0.20", "0.50", "0.70"));

        PriceRecommendation advice = outcome.recommendation();
        assertThat(outcome.noRecommendationReason()).isNull();
        assertThat(advice.range().floorPrice()).isEqualByComparingTo("50.00");
        assertThat(advice.range().ceilingPrice()).isEqualByComparingTo("133.33");
        assertThat(advice.element().advisory()).isTrue();
        assertThat(advice.element().runningUnitPrice()).isEqualByComparingTo("80.00");
        assertThat(advice.element().amount()).isEqualByComparingTo("-10.00");
        assertThat(advice.element().ruleId()).isEqualTo("target-margin-v1");
        assertThat(advice.trace().modelVersion()).isEqualTo("target-margin-v1");
        assertThat(advice.trace().bandSetVersion()).isEqualTo("2026-H2");
        assertThat(advice.trace().guidanceBandId()).isEqualTo(7L);
        assertThat(advice.trace().costVersion()).isEqualTo(3L);
    }

    @Test
    void theRecommendationStaysInsideTheBandAfterRounding() {
        // floor 10 / 0.7 = 14.2857..., target 10 / 0.67 = 14.9253..., ceiling 10 / 0.66 = 15.1515...
        PriceRecommendation advice = recommend("100", "100", cost("10"), band("0.30", "0.33", "0.34"))
                .recommendation();

        assertThat(advice.range().floorPrice()).isEqualByComparingTo("14.29");
        assertThat(advice.range().ceilingPrice()).isEqualByComparingTo("15.15");
        assertThat(advice.element().runningUnitPrice()).isEqualByComparingTo("14.93");
    }

    @Test
    void doesNotAdviseAboveListUnlessTheFloorRequiresIt() {
        assertThat(recommend("70", "70", cost("40"), band("0.20", "0.50", "0.70"))
                .recommendation().element().runningUnitPrice()).isEqualByComparingTo("70");
        assertThat(recommend("45", "45", cost("40"), band("0.20", "0.50", "0.70"))
                .recommendation().element().runningUnitPrice()).isEqualByComparingTo("50");
    }

    @Test
    void aCeilingOfOneHasNoUpperPriceAndATargetOfOneStopsAtList() {
        PriceRecommendation advice = recommend("100", "90", cost("40"), band("0.20", "1", "1")).recommendation();

        assertThat(advice.range().ceilingPrice()).isNull();
        assertThat(advice.element().runningUnitPrice()).isEqualByComparingTo("100");
    }

    @Test
    void roundsToTheCurrencysMinorUnits() {
        PriceRecommendation advice = TargetMarginModel.recommend(new BigDecimal("1000"), new BigDecimal("900"), "JPY",
                Optional.of(unitCost("100", "JPY", TODAY)), band("0.30", "0.50", "0.70"), TODAY).recommendation();

        assertThat(advice.range().floorPrice()).isEqualTo(new BigDecimal("143"));
        assertThat(advice.range().ceilingPrice()).isEqualTo(new BigDecimal("333"));
        assertThat(advice.element().runningUnitPrice()).isEqualTo(new BigDecimal("200"));
    }

    @Test
    void confidenceAddsUpFromItsStatedFactors() {
        PriceRecommendation strong = recommend("100", "90", cost("40"), band("0.20", "0.50", "0.70"))
                .recommendation();
        PriceRecommendation weak = TargetMarginModel.recommend(new BigDecimal("100"), new BigDecimal("40"), "USD",
                Optional.of(unitCost("40", "USD", TODAY.minusMonths(3))),
                resolution("0.20", "0.50", "0.70", GuidanceBandScope.SEGMENT), TODAY).recommendation();

        assertThat(strong.confidence()).isEqualByComparingTo("0.90");
        assertThat(strong.trace().confidenceFactors())
                .containsExactly("PRODUCT_SPECIFIC_BAND", "RECENT_COST", "CURRENT_PRICE_IN_RANGE");
        assertThat(weak.confidence()).isEqualByComparingTo("0.40");
        assertThat(weak.trace().confidenceFactors()).isEmpty();
    }

    @Test
    void givesNoAdviceRatherThanInventingOne() {
        GuidanceBandResolution band = band("0.20", "0.50", "0.70");

        assertThat(recommend("100", "90", cost("40"), GuidanceBandResolution.notFound("none"))
                .noRecommendationReason()).isEqualTo("NO_GUIDANCE_BAND");
        assertThat(recommend("100", "90", Optional.empty(), band).noRecommendationReason())
                .isEqualTo("MARGIN_COST_MISSING");
        assertThat(recommend("100", "90", Optional.of(unitCost("40", "EUR", TODAY)), band).noRecommendationReason())
                .isEqualTo("MARGIN_COST_CURRENCY_MISMATCH");
        assertThat(recommend("100", "90", cost("0"), band).noRecommendationReason()).isEqualTo("COST_NOT_POSITIVE");
        assertThat(recommend("100", "90", cost("40"), band("1", "1", "1")).noRecommendationReason())
                .isEqualTo("BAND_UNREACHABLE");
        // 10 / 0.7 = 14.2857...: no price in cents lies in a band of exactly 30%
        TargetMarginModel.Outcome narrow = recommend("100", "90", cost("10"), band("0.30", "0.30", "0.30"));
        assertThat(narrow.noRecommendationReason()).isEqualTo("BAND_UNREACHABLE");
        assertThat(narrow.recommendation()).isNull();
    }

    private static TargetMarginModel.Outcome recommend(String list, String current, Optional<UnitCost> cost,
                                                       GuidanceBandResolution band) {
        return TargetMarginModel.recommend(new BigDecimal(list), new BigDecimal(current), "USD", cost, band, TODAY);
    }

    private static Optional<UnitCost> cost(String unitCost) {
        return Optional.of(unitCost(unitCost, "USD", TODAY.minusMonths(1)));
    }

    private static UnitCost unitCost(String unitCost, String currency, LocalDate effectiveFrom) {
        return new UnitCost("P1", "SEAT", new BigDecimal(unitCost), currency, effectiveFrom, 3, Map.of());
    }

    private static GuidanceBandResolution band(String floor, String target, String ceiling) {
        return resolution(floor, target, ceiling, GuidanceBandScope.PRODUCT);
    }

    private static GuidanceBandResolution resolution(String floor, String target, String ceiling,
                                                     GuidanceBandScope scope) {
        return GuidanceBandResolution.found(GuidanceBandDto.builder().id(7L).bandSetVersion("2026-H2")
                .floorPct(new BigDecimal(floor)).targetPct(new BigDecimal(target))
                .ceilingPct(new BigDecimal(ceiling)).build(), scope);
    }
}
