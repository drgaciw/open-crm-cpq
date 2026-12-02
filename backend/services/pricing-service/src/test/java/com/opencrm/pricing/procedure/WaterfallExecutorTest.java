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
        assertThat(result.elements()).extracting(PriceElement::stepType).containsExactly(
                WaterfallStepType.LIST_PRICE, WaterfallStepType.BASE_PRICE, WaterfallStepType.DISCOUNT,
                WaterfallStepType.DISCOUNT, WaterfallStepType.SURCHARGE);
        assertThat(result.elements().stream().map(PriceElement::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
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
}
