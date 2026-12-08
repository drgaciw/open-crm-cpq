package com.opencrm.pricing.ratetier;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-337 RateTierEvaluator deterministic rating & validation")
class RateTierEvaluatorTest {

    private static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);
    private static final String TENANT = "00000000-0000-4000-8000-00000000c0de";
    private static final String UUID_SCHED = "11111111-1111-4111-8111-111111111111";

    private static RateTierEvaluator.ScheduleSnapshot snapshot(
            RateTierModel model,
            List<RateTierEvaluator.TierSpec> tiers) {
        return new RateTierEvaluator.ScheduleSnapshot(
                UUID_SCHED, 1, TENANT, "SKU-API-CALLS", "API_CALL", "USD",
                model, "CALL", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), tiers);
    }

    private static List<RateTierEvaluator.TierSpec> threeTiers() {
        return List.of(
                new RateTierEvaluator.TierSpec(1, new BigDecimal("0"), new BigDecimal("100"),
                        new BigDecimal("1.0000"), new BigDecimal("10.00")),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), new BigDecimal("500"),
                        new BigDecimal("0.7500"), new BigDecimal("5.00")),
                new RateTierEvaluator.TierSpec(3, new BigDecimal("500"), null,
                        new BigDecimal("0.5000"), new BigDecimal("0.00")));
    }

    @Test
    @DisplayName("GRADUATED rates marginal slices per bracket and emits PriceElements summing to total")
    void graduatedMarginalSlices() {
        RateTierEvaluationResponse result = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()),
                new BigDecimal("650"),
                AS_OF);

        // Tier 1: 100 * 1.0000 + 10.00 = 110.00
        // Tier 2: 400 * 0.7500 + 5.00 = 305.00
        // Tier 3: 150 * 0.5000 + 0.00 = 75.00
        // Total = 490.00; effectiveUnitRate = 490 / 650 = 0.753846... -> 0.7538 HALF_UP
        assertThat(result.totalAmount()).isEqualTo(new BigDecimal("490.00"));
        assertThat(result.effectiveUnitRate()).isEqualTo(new BigDecimal("0.7538"));
        assertThat(result.tierBreakdowns()).hasSize(3);
        assertThat(result.tierBreakdowns().get(0).quantityInTier()).isEqualByComparingTo("100");
        assertThat(result.tierBreakdowns().get(0).tierAmount()).isEqualTo(new BigDecimal("110.00"));
        assertThat(result.tierBreakdowns().get(1).quantityInTier()).isEqualByComparingTo("400");
        assertThat(result.tierBreakdowns().get(1).tierAmount()).isEqualTo(new BigDecimal("305.00"));
        assertThat(result.tierBreakdowns().get(2).quantityInTier()).isEqualByComparingTo("150");
        assertThat(result.tierBreakdowns().get(2).tierAmount()).isEqualTo(new BigDecimal("75.00"));

        assertThat(result.priceElements()).hasSize(3);
        assertThat(result.priceElements()).extracting(PriceElement::stage)
                .containsOnly(ProcedureStageType.TIER_VOLUME);
        assertThat(result.priceElements().get(0).stepType()).isEqualTo(WaterfallStepType.BASE_PRICE);
        assertThat(result.priceElements().get(1).stepType()).isEqualTo(WaterfallStepType.SURCHARGE);
        assertThat(result.priceElements().get(2).stepType()).isEqualTo(WaterfallStepType.SURCHARGE);
        BigDecimal sumElements = result.priceElements().stream()
                .map(PriceElement::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sumElements).isEqualTo(result.totalAmount());
        assertThat(result.traceDigest()).matches("^[0-9a-f]{64}$");
    }

    @Test
    @DisplayName("GRADUATED at exact boundary 100 only activates tier 1; zero usage emits 0.00")
    void graduatedBoundaryAndZero() {
        RateTierEvaluationResponse at100 = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()),
                new BigDecimal("100"),
                AS_OF);
        assertThat(at100.tierBreakdowns()).hasSize(1);
        assertThat(at100.totalAmount()).isEqualTo(new BigDecimal("110.00"));
        assertThat(at100.effectiveUnitRate()).isEqualTo(new BigDecimal("1.1000"));

        RateTierEvaluationResponse at0 = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()),
                BigDecimal.ZERO,
                AS_OF);
        assertThat(at0.totalAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(at0.effectiveUnitRate()).isEqualTo(new BigDecimal("0.0000"));
        assertThat(at0.tierBreakdowns()).isEmpty();
        assertThat(at0.priceElements()).hasSize(1);
        assertThat(at0.priceElements().getFirst().amount()).isEqualTo(new BigDecimal("0.00"));
    }

    @Test
    @DisplayName("VOLUME rates all units at the matching bracket unitRate + flatFee across boundaries")
    void volumeAllUnitsAtMatchingTier() {
        var sched = snapshot(RateTierModel.VOLUME, threeTiers());

        // qty = 100 -> tier 1: 100 * 1.0000 + 10.00 = 110.00
        RateTierEvaluationResponse at100 = RateTierEvaluator.evaluate(sched, new BigDecimal("100"), AS_OF);
        assertThat(at100.tierBreakdowns()).singleElement().satisfies(b -> {
            assertThat(b.tierOrder()).isEqualTo(1);
            assertThat(b.tierAmount()).isEqualTo(new BigDecimal("110.00"));
        });
        assertThat(at100.totalAmount()).isEqualTo(new BigDecimal("110.00"));

        // qty = 101 -> tier 2: 101 * 0.7500 + 5.00 = 80.75
        RateTierEvaluationResponse at101 = RateTierEvaluator.evaluate(sched, new BigDecimal("101"), AS_OF);
        assertThat(at101.tierBreakdowns()).singleElement().satisfies(b -> {
            assertThat(b.tierOrder()).isEqualTo(2);
            assertThat(b.unitRate()).isEqualTo(new BigDecimal("0.7500"));
            assertThat(b.flatFee()).isEqualTo(new BigDecimal("5.00"));
        });
        assertThat(at101.totalAmount()).isEqualTo(new BigDecimal("80.75"));
        // 80.75 / 101 = 0.799504... -> 0.7995 HALF_UP
        assertThat(at101.effectiveUnitRate()).isEqualTo(new BigDecimal("0.7995"));

        // qty = 650 -> tier 3: 650 * 0.5000 + 0.00 = 325.00
        RateTierEvaluationResponse at650 = RateTierEvaluator.evaluate(sched, new BigDecimal("650"), AS_OF);
        assertThat(at650.totalAmount()).isEqualTo(new BigDecimal("325.00"));
        assertThat(at650.effectiveUnitRate()).isEqualTo(new BigDecimal("0.5000"));
    }

    @Test
    @DisplayName("STAIRSTEP charges flat bracket fee for matching tier and computes scale-4 effective unit rate")
    void stairstepFlatBracketFee() {
        List<RateTierEvaluator.TierSpec> steps = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"),
                        BigDecimal.ZERO, new BigDecimal("50.00")),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), new BigDecimal("500"),
                        BigDecimal.ZERO, new BigDecimal("200.00")),
                new RateTierEvaluator.TierSpec(3, new BigDecimal("500"), null,
                        BigDecimal.ZERO, new BigDecimal("500.00")));
        var sched = snapshot(RateTierModel.STAIRSTEP, steps);

        RateTierEvaluationResponse at0 = RateTierEvaluator.evaluate(sched, BigDecimal.ZERO, AS_OF);
        assertThat(at0.totalAmount()).isEqualTo(new BigDecimal("50.00"));
        assertThat(at0.effectiveUnitRate()).isEqualTo(new BigDecimal("0.0000"));

        RateTierEvaluationResponse at250 = RateTierEvaluator.evaluate(sched, new BigDecimal("250"), AS_OF);
        assertThat(at250.tierBreakdowns()).singleElement().satisfies(b -> {
            assertThat(b.tierOrder()).isEqualTo(2);
            assertThat(b.unitRate()).isEqualTo(new BigDecimal("0.0000"));
            assertThat(b.flatFee()).isEqualTo(new BigDecimal("200.00"));
        });
        assertThat(at250.totalAmount()).isEqualTo(new BigDecimal("200.00"));
        assertThat(at250.effectiveUnitRate()).isEqualTo(new BigDecimal("0.8000"));

        RateTierEvaluationResponse at600 = RateTierEvaluator.evaluate(sched, new BigDecimal("600"), AS_OF);
        assertThat(at600.totalAmount()).isEqualTo(new BigDecimal("500.00"));
        // 500 / 600 = 0.833333... -> 0.8333
        assertThat(at600.effectiveUnitRate()).isEqualTo(new BigDecimal("0.8333"));
    }

    @Test
    @DisplayName("HALF_UP rounding applies at scale 4 for unitRate and scale 2 for monetary totals")
    void roundingHalfUpScalePrecision() {
        List<RateTierEvaluator.TierSpec> tiers = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        new BigDecimal("0.33335"), new BigDecimal("0.00")));
        RateTierEvaluationResponse res = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, tiers),
                new BigDecimal("1.5"),
                AS_OF);
        // unitRate 0.33335 -> 0.3334; 1.5 * 0.3334 = 0.5001 -> 0.50
        assertThat(res.tierBreakdowns().getFirst().unitRate()).isEqualTo(new BigDecimal("0.3334"));
        assertThat(res.totalAmount()).isEqualTo(new BigDecimal("0.50"));
        // 0.50 / 1.5 = 0.333333 -> 0.3333
        assertThat(res.effectiveUnitRate()).isEqualTo(new BigDecimal("0.3333"));
    }

    @Test
    @DisplayName("deterministic replay produces byte-for-byte identical outputs and traceDigest regardless of input tier order")
    void deterministicReplayAndDigestSensitivity() {
        List<RateTierEvaluator.TierSpec> reversedInput = List.of(
                threeTiers().get(2), threeTiers().get(0), threeTiers().get(1));

        RateTierEvaluationResponse baseline = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()), new BigDecimal("650"), AS_OF);

        for (int i = 0; i < 20; i++) {
            RateTierEvaluationResponse replay = RateTierEvaluator.evaluate(
                    snapshot(RateTierModel.GRADUATED, reversedInput), new BigDecimal("650.0000"), AS_OF);
            assertThat(replay).isEqualTo(baseline);
            assertThat(replay.traceDigest()).isEqualTo(baseline.traceDigest());
        }

        // Changing quantity changes traceDigest
        RateTierEvaluationResponse differentQty = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()), new BigDecimal("651"), AS_OF);
        assertThat(differentQty.traceDigest()).isNotEqualTo(baseline.traceDigest());

        // Changing asOfDate changes traceDigest
        RateTierEvaluationResponse differentDate = RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()), new BigDecimal("650"), AS_OF.plusDays(1));
        assertThat(differentDate.traceDigest()).isNotEqualTo(baseline.traceDigest());
    }

    @Test
    @DisplayName("validation fails closed on non-zero start, gaps, overlaps, early unbounded tier, negative values, and excess quantity")
    void validationFailClosed() {
        // Non-zero start
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ONE, null, BigDecimal.ONE, BigDecimal.ZERO)));

        // Gap between tiers (100 vs 101)
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("101"), null, BigDecimal.ONE, BigDecimal.ZERO)));

        // Overlapping tiers (100 vs 90)
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("90"), null, BigDecimal.ONE, BigDecimal.ZERO)));

        // Unbounded tier not at end
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null, BigDecimal.ONE, BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), null, BigDecimal.ONE, BigDecimal.ZERO)));

        // Duplicate tier order
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(1, new BigDecimal("100"), null, BigDecimal.ONE, BigDecimal.ZERO)));

        // Negative unitRate
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null, new BigDecimal("-0.01"), BigDecimal.ZERO)));

        // Negative flatFee
        assertInvalidSchedule(List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null, BigDecimal.ONE, new BigDecimal("-1.00"))));

        // Negative quantity -> INVALID_USAGE_QUANTITY
        assertThatThrownBy(() -> RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, threeTiers()), new BigDecimal("-1"), AS_OF))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_QUANTITY_CODE);
                });

        // Quantity exceeding bounded top tier -> INVALID_USAGE_QUANTITY
        List<RateTierEvaluator.TierSpec> boundedOnly = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO));
        assertThatThrownBy(() -> RateTierEvaluator.evaluate(
                snapshot(RateTierModel.GRADUATED, boundedOnly), new BigDecimal("101"), AS_OF))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode())
                        .isEqualTo(RateTierEvaluator.INVALID_QUANTITY_CODE));
    }

    private static void assertInvalidSchedule(List<RateTierEvaluator.TierSpec> badTiers) {
        assertThatThrownBy(() -> RateTierEvaluator.validateAndNormalizeTiers(badTiers))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(be.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_SCHEDULE_CODE);
                });
    }
}
