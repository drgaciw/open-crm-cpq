package com.opencrm.pricing.procedure;

import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.MarginFacts.BandPosition;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.opencrm.pricing.procedure.ProcedureStageType.ADJUSTMENTS;
import static com.opencrm.pricing.procedure.ProcedureStageType.CONTRACTED_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.LIST_PRICE;
import static com.opencrm.pricing.procedure.ProcedureStageType.MARGIN_GUIDANCE;
import static com.opencrm.pricing.procedure.ProcedureStageType.TIER_VOLUME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-432 waterfall executor and stages")
class WaterfallExecutorTest {

    private static final List<ProcedureStageType> FULL =
            List.of(LIST_PRICE, CONTRACTED_PRICE, TIER_VOLUME, ADJUSTMENTS, MARGIN_GUIDANCE);

    private final WaterfallExecutor executor = new WaterfallExecutor();

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    private static Adjustment adjustment(String id, Adjustment.Kind kind, String value, int priority) {
        return new Adjustment(id, null, kind, d(value), priority);
    }

    private static LineInputs inputs(int quantity, String contracted, String cost, List<Adjustment> adjustments) {
        return new LineInputs("SKU-1", quantity, d("100"), contracted == null ? null : d(contracted),
                List.of(new VolumeTier("t10", 10, d("0.10")), new VolumeTier("t100", 100, d("0.20"))),
                adjustments, cost == null ? null : d(cost),
                new Guidance(d("0.20"), d("0.30"), d("0.50"), "2026-H2"));
    }

    private WaterfallExecution run(List<ProcedureStageType> stages, LineInputs inputs) {
        return executor.execute(new ProcedureDefinition("standard", 3, stages), inputs);
    }

    @Test
    void runsAllStagesInOrderAndTracesEachChange() {
        WaterfallExecution result = run(FULL, inputs(10, "80", "50",
                List.of(adjustment("fee", Adjustment.Kind.AMOUNT_SURCHARGE, "3", 1),
                        adjustment("promo", Adjustment.Kind.PERCENT_DISCOUNT, "0.50", 5))));

        // 100 list -> 80 contracted -> 72 tier -> 36 promo (higher priority) -> 39 fee
        assertThat(result.netUnitPrice()).isEqualByComparingTo("39");
        assertThat(result.netLinePrice()).isEqualByComparingTo("390");
        assertThat(result.procedureKey()).isEqualTo("standard");
        assertThat(result.procedureVersion()).isEqualTo(3);
        assertThat(result.elements()).extracting(element -> element.stepType()).containsExactly(
                WaterfallStepType.LIST_PRICE, WaterfallStepType.BASE_PRICE, WaterfallStepType.DISCOUNT,
                WaterfallStepType.DISCOUNT, WaterfallStepType.SURCHARGE);
        assertThat(result.elements().stream().map(element -> element.amount()).reduce(BigDecimal.ZERO, (left, right) -> left.add(right)))
                .isEqualByComparingTo(result.netUnitPrice());
        // (39 - 50) / 39
        assertThat(result.margin().marginPct()).isEqualByComparingTo("-0.2821");
        assertThat(result.margin().position()).isEqualTo(BandPosition.BELOW_FLOOR);
        assertThat(result.margin().bandSetVersion()).isEqualTo("2026-H2");
    }

    @Test
    void stageOrderComesFromTheProcedure() {
        LineInputs inputs = inputs(10, null, null,
                List.of(adjustment("off", Adjustment.Kind.AMOUNT_DISCOUNT, "10", 0)));

        assertThat(run(List.of(LIST_PRICE, TIER_VOLUME, ADJUSTMENTS), inputs).netUnitPrice())
                .isEqualByComparingTo("80");
        assertThat(run(List.of(LIST_PRICE, ADJUSTMENTS, TIER_VOLUME), inputs).netUnitPrice())
                .isEqualByComparingTo("81");
    }

    @Test
    void stagesWithoutInputsOrNotInTheProcedureChangeNothing() {
        WaterfallExecution result = run(FULL, inputs(9, null, null, List.of()));
        assertThat(result.netUnitPrice()).isEqualByComparingTo("100");
        assertThat(result.elements()).hasSize(1);
        assertThat(result.margin()).isNull();

        assertThat(run(List.of(LIST_PRICE), inputs(500, "1", "1", List.of())).netUnitPrice())
                .isEqualByComparingTo("100");
    }

    @ParameterizedTest
    @CsvSource({"9,100", "10,90", "99,90", "100,80"})
    void highestReachedTierWins(int quantity, String unitPrice) {
        assertThat(run(List.of(LIST_PRICE, TIER_VOLUME), inputs(quantity, null, null, List.of())).netUnitPrice())
                .isEqualByComparingTo(unitPrice);
    }

    @ParameterizedTest
    @CsvSource({"80.01,BELOW_FLOOR", "80,BELOW_TARGET", "70,WITHIN_BAND", "50,WITHIN_BAND", "49.99,ABOVE_CEILING"})
    void marginBandBoundaries(String cost, BandPosition position) {
        assertThat(run(List.of(LIST_PRICE, MARGIN_GUIDANCE), inputs(1, null, cost, List.of())).margin().position())
                .isEqualTo(position);
    }

    @ParameterizedTest
    @EnumSource(ProcedureStageType.class)
    void eachStageIsAPureFunction(ProcedureStageType type) {
        LineInputs inputs = inputs(10, "80", "50",
                List.of(adjustment("a", Adjustment.Kind.PERCENT_DISCOUNT, "0.10", 0)));
        PricingStage.State before = new PricingStage.State(d("100.000000"), null);

        PricingStage.Output first = PricingStages.of(type).apply(before, inputs);
        PricingStage.Output second = PricingStages.of(type).apply(before, inputs);

        assertThat(second).isEqualTo(first);
        assertThat(before).isEqualTo(new PricingStage.State(d("100.000000"), null));
    }

    @Test
    void resultDoesNotDependOnAdjustmentListOrderAndInputsAreCopied() {
        List<Adjustment> mutable = new ArrayList<>(List.of(
                adjustment("b", Adjustment.Kind.AMOUNT_DISCOUNT, "10", 0),
                adjustment("a", Adjustment.Kind.PERCENT_DISCOUNT, "0.50", 0)));
        LineInputs inputs = inputs(1, null, null, mutable);
        LineInputs reversed = inputs(1, null, null, mutable.reversed().stream().toList());
        mutable.clear();

        assertThat(run(FULL, inputs).netUnitPrice()).isEqualByComparingTo("40");
        assertThat(run(FULL, reversed)).isEqualTo(run(FULL, inputs));
    }

    @Test
    void rejectsAPriceBelowZero() {
        LineInputs inputs = inputs(1, null, null,
                List.of(adjustment("too-much", Adjustment.Kind.AMOUNT_DISCOUNT, "101", 0)));
        assertThatThrownBy(() -> run(FULL, inputs)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("too-much");
    }

    @Test
    void rejectsAmbiguousInputs() {
        Adjustment same = adjustment("dup", Adjustment.Kind.AMOUNT_DISCOUNT, "1", 0);
        assertThatThrownBy(() -> inputs(1, null, null, List.of(same, same)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LineInputs("SKU-1", 1, d("1"), null,
                List.of(new VolumeTier("x", 5, d("0.1")), new VolumeTier("y", 5, d("0.2"))), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidProcedures() {
        for (List<ProcedureStageType> stages : List.of(
                List.<ProcedureStageType>of(),
                List.of(ADJUSTMENTS, LIST_PRICE),
                List.of(LIST_PRICE, ADJUSTMENTS, ADJUSTMENTS),
                List.of(LIST_PRICE, MARGIN_GUIDANCE, ADJUSTMENTS))) {
            assertThatThrownBy(() -> new ProcedureDefinition("k", 1, stages))
                    .as(stages.toString()).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("DRG-1023 AC-MG-1: 78.66 price / 55.00 cost on 0.25/0.35/0.50 band yields margin 0.3008 BELOW_TARGET")
    void drg1023AcMg1WorkedMarginAndBandClassification() {
        LineInputs line = new LineInputs("SKU-MG", 1, d("78.66"), null, List.of(), List.of(), d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        WaterfallExecution result = run(List.of(LIST_PRICE, MARGIN_GUIDANCE), line);

        assertThat(result.margin()).isNotNull();
        assertThat(result.margin().marginPct()).isEqualTo(d("0.3008"));
        assertThat(result.margin().position()).isEqualTo(BandPosition.BELOW_TARGET);
        assertThat(result.margin().bandSetVersion()).isEqualTo("2026-H2");
    }

    @ParameterizedTest
    @CsvSource({
            "75.01,0.2499,BELOW_FLOOR",
            "75.00,0.2500,BELOW_TARGET",
            "65.00,0.3500,WITHIN_BAND",
            "50.00,0.5000,WITHIN_BAND",
            "49.99,0.5001,ABOVE_CEILING"
    })
    @DisplayName("DRG-1023 AC-MG-2: exact boundary edges on 0.25/0.35/0.50 band (floor and ceiling inclusive)")
    void drg1023AcMg2ExactBandBoundaryEdges(String cost, String expectedMargin, BandPosition expectedPosition) {
        LineInputs line = new LineInputs("SKU-MG", 1, d("100.00"), null, List.of(), List.of(), d(cost),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        WaterfallExecution result = run(List.of(LIST_PRICE, MARGIN_GUIDANCE), line);

        assertThat(result.margin()).isNotNull();
        assertThat(result.margin().marginPct()).isEqualTo(d(expectedMargin));
        assertThat(result.margin().position()).isEqualTo(expectedPosition);
    }

    @Test
    @DisplayName("DRG-1023 AC-MG-4: missing guidance band still computes margin with null position and bandSetVersion")
    void drg1023AcMg4NoBandReturnsMarginWithNullPositionAndVersion() {
        LineInputs line = new LineInputs("SKU-MG", 1, d("78.66"), null, List.of(), List.of(), d("55.00"), null);

        WaterfallExecution result = run(List.of(LIST_PRICE, MARGIN_GUIDANCE), line);

        assertThat(result.margin()).isNotNull();
        assertThat(result.margin().marginPct()).isEqualTo(d("0.3008"));
        assertThat(result.margin().position()).isNull();
        assertThat(result.margin().bandSetVersion()).isNull();
    }

    @Test
    @DisplayName("DRG-1023 AC-MG-5: MARGIN_GUIDANCE is observe-only and never mutates unit price, line total, or elements")
    void drg1023AcMg5ObserveOnlyNeverMutatesPrice() {
        LineInputs belowFloorLine = new LineInputs("SKU-MG", 12, d("78.66"), null, List.of(), List.of(), d("90.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        WaterfallExecution withoutMargin = run(List.of(LIST_PRICE), belowFloorLine);
        WaterfallExecution withMargin = run(List.of(LIST_PRICE, MARGIN_GUIDANCE), belowFloorLine);

        assertThat(withMargin.netUnitPrice()).isEqualTo(withoutMargin.netUnitPrice());
        assertThat(withMargin.netLinePrice()).isEqualTo(withoutMargin.netLinePrice());
        assertThat(withMargin.elements()).isEqualTo(withoutMargin.elements());
        assertThat(withMargin.margin().position()).isEqualTo(BandPosition.BELOW_FLOOR);
    }

    @Test
    @DisplayName("DRG-1030 AC-WF-1: 100.00 -> tier >=100 (8%) 92.00 -> adj A prio 20 (10%) 82.80 -> adj B prio 10 (5%) 78.66 x 120 = 9439.20")
    void drg1030AcWf1WorkedWaterfallExample() {
        LineInputs line = new LineInputs(
                "SKU-WF",
                120,
                d("100.00"),
                null,
                List.of(new VolumeTier("tier-100", 100, d("0.08"))),
                List.of(
                        adjustment("adj-b", Adjustment.Kind.PERCENT_DISCOUNT, "0.05", 10),
                        adjustment("adj-a", Adjustment.Kind.PERCENT_DISCOUNT, "0.10", 20)),
                d("55.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));

        WaterfallExecution result = run(FULL, line);

        assertThat(result.elements()).extracting(element -> element.runningUnitPrice())
                .containsExactly(d("100.000000"), d("92.000000"), d("82.800000"), d("78.660000"));
        assertThat(result.netUnitPrice()).isEqualTo(d("78.660000"));
        assertThat(result.netLinePrice()).isEqualByComparingTo("9439.20");
        assertThat(new com.opencrm.pricing.currency.CurrencyRounding(java.math.RoundingMode.HALF_UP)
                .round(result.netLinePrice(), "USD")).isEqualTo(d("9439.20"));
        assertThat(result.elements().stream().map(element -> element.amount()).reduce(BigDecimal.ZERO, (left, right) -> left.add(right)))
                .isEqualTo(result.netUnitPrice());
        assertThat(result.margin().marginPct()).isEqualTo(d("0.3008"));
        assertThat(result.margin().position()).isEqualTo(BandPosition.BELOW_TARGET);
    }

    @Test
    @DisplayName("DRG-1030 AC-WF-3: equal-priority adjustments execute deterministically in lexical ruleId order")
    void drg1030AcWf3EqualPriorityLexicalRuleIdOrder() {
        Adjustment adjA = adjustment("rule-a", Adjustment.Kind.PERCENT_DISCOUNT, "0.10", 10);
        Adjustment adjB = adjustment("rule-b", Adjustment.Kind.AMOUNT_DISCOUNT, "10.00", 10);

        // Order rule-a (100 -> 90) then rule-b (90 -> 80); reversed order would produce (100 -> 90 -> 81)
        WaterfallExecution ba = run(List.of(LIST_PRICE, ADJUSTMENTS),
                new LineInputs("SKU-WF", 1, d("100.00"), null, List.of(), List.of(adjB, adjA), null, null));
        WaterfallExecution ab = run(List.of(LIST_PRICE, ADJUSTMENTS),
                new LineInputs("SKU-WF", 1, d("100.00"), null, List.of(), List.of(adjA, adjB), null, null));

        assertThat(ba.netUnitPrice()).isEqualTo(d("80.000000"));
        assertThat(ba).isEqualTo(ab);
        assertThat(ba.elements()).extracting(element -> element.ruleId()).containsExactly(null, "rule-a", "rule-b");
    }

    @Test
    @DisplayName("DRG-1030 AC-WF-5 & AC-WF-6: zero-price line avoids margin div-by-zero; 33.333333 x 3 = 99.999999 -> 100.00 USD")
    void drg1030AcWf5AndAcWf6PrecisionAndRounding() {
        LineInputs zeroPrice = new LineInputs("SKU-ZERO", 5, d("0.00"), null, List.of(), List.of(), d("10.00"),
                new Guidance(d("0.25"), d("0.35"), d("0.50"), "2026-H2"));
        WaterfallExecution zeroResult = run(List.of(LIST_PRICE, MARGIN_GUIDANCE), zeroPrice);
        assertThat(zeroResult.netUnitPrice()).isEqualTo(d("0.000000"));
        assertThat(zeroResult.margin()).isNull();

        LineInputs repeating = new LineInputs("SKU-PREC", 3, d("33.333333"), null, List.of(), List.of(), null, null);
        WaterfallExecution precisionResult = run(List.of(LIST_PRICE), repeating);
        assertThat(precisionResult.netUnitPrice()).isEqualTo(d("33.333333"));
        assertThat(precisionResult.netLinePrice()).isEqualTo(d("99.999999"));
        assertThat(new com.opencrm.pricing.currency.CurrencyRounding(java.math.RoundingMode.HALF_UP)
                .round(precisionResult.netLinePrice(), "USD")).isEqualTo(d("100.00"));
    }
}
