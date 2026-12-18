package com.opencrm.pricing.ratetier;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-337 / DRG-471 parity & deterministic replay regression suite verifying exact
 * {@code [0, U_1]} / {@code (L_k, U_k]} bracket semantics, {@code REQ-usage-tier-rating.md}
 * worked examples, BigDecimal HALF_UP scale 4/2 rounding, and order-independent SHA-256
 * {@code traceDigest} determinism.
 */
@Tag("unit")
class RateTierDeterminismAndParityTest {

    private static final LocalDate AS_OF = LocalDate.of(2026, 6, 15);
    private static final LocalDate VALID_FROM = LocalDate.of(2026, 1, 1);

    @Test
    void graduatedBoundaryAndWorkedExampleParity() {
        var snapshot = standardThreeTierSnapshot(RateTierModel.GRADUATED);

        // Q = 0 -> $0.00, effectiveUnitRate = 0.0000
        var r0 = RateTierEvaluator.evaluate(snapshot, BigDecimal.ZERO, AS_OF);
        assertThat(r0.totalAmount()).isEqualByComparingTo("0.00");
        assertThat(r0.effectiveUnitRate()).isEqualByComparingTo("0.0000");
        assertThat(r0.tierBreakdowns()).isEmpty();

        // Q = 100 -> [0, 100] Tier 1 only: 100 * 1.0000 = $100.00
        var r100 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100"), AS_OF);
        assertThat(r100.totalAmount()).isEqualByComparingTo("100.00");
        assertThat(r100.tierBreakdowns()).hasSize(1);
        assertThat(r100.tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);

        // Q = 100.0001 -> enters Tier 2 (100, 500]: 100.00 + round2(0.0001 * 0.75 + 10.00) = 110.00
        var r100Plus = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100.0001"), AS_OF);
        assertThat(r100Plus.tierBreakdowns()).hasSize(2);
        assertThat(r100Plus.tierBreakdowns().get(1).tierOrder()).isEqualTo(2);
        assertThat(r100Plus.totalAmount()).isEqualByComparingTo("110.00");

        // Q = 500 -> Tier 1 + Tier 2 only: 100.00 + (400 * 0.75 + 10.00) = 410.00
        var r500 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("500"), AS_OF);
        assertThat(r500.tierBreakdowns()).hasSize(2);
        assertThat(r500.totalAmount()).isEqualByComparingTo("410.00");

        // Q = 500.0001 -> enters Tier 3 (500, INF)
        var r500Plus = RateTierEvaluator.evaluate(snapshot, new BigDecimal("500.0001"), AS_OF);
        assertThat(r500Plus.tierBreakdowns()).hasSize(3);
        assertThat(r500Plus.tierBreakdowns().get(2).tierOrder()).isEqualTo(3);

        // REQ worked example: Q = 600 -> 100.00 + 310.00 + 50.00 = $460.00
        var r600 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("600"), AS_OF);
        assertThat(r600.totalAmount()).isEqualByComparingTo("460.00");
        assertThat(r600.effectiveUnitRate()).isEqualByComparingTo("0.7667");
        assertThat(r600.tierBreakdowns()).hasSize(3);
        assertThat(r600.tierBreakdowns().get(0).tierAmount()).isEqualByComparingTo("100.00");
        assertThat(r600.tierBreakdowns().get(1).tierAmount()).isEqualByComparingTo("310.00");
        assertThat(r600.tierBreakdowns().get(2).tierAmount()).isEqualByComparingTo("50.00");
    }

    @Test
    void volumeBoundaryAndWorkedExampleParity() {
        var snapshot = standardThreeTierSnapshot(RateTierModel.VOLUME);

        // Q = 0 -> Tier 1 [0, 100] = $0.00
        var r0 = RateTierEvaluator.evaluate(snapshot, BigDecimal.ZERO, AS_OF);
        assertThat(r0.tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);
        assertThat(r0.totalAmount()).isEqualByComparingTo("0.00");

        // Q = 100 -> Tier 1 [0, 100]: 100 * 1.0000 = $100.00
        var r100 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100"), AS_OF);
        assertThat(r100.tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);
        assertThat(r100.totalAmount()).isEqualByComparingTo("100.00");

        // Q = 100.0001 -> Tier 2 (100, 500]: 100.0001 * 0.75 + 10.00 = 85.000075 -> $85.00
        var r100Plus = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100.0001"), AS_OF);
        assertThat(r100Plus.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(r100Plus.totalAmount()).isEqualByComparingTo("85.00");

        // REQ worked example: Q = 250 -> Tier 2 (100, 500]: 250 * 0.75 + 10.00 = $197.50
        var r250 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("250"), AS_OF);
        assertThat(r250.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(r250.totalAmount()).isEqualByComparingTo("197.50");

        // Q = 500 -> stays in Tier 2 (100, 500]: 500 * 0.75 + 10.00 = $385.00
        var r500 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("500"), AS_OF);
        assertThat(r500.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(r500.totalAmount()).isEqualByComparingTo("385.00");

        // Q = 500.0001 -> moves to Tier 3 (500, INF): 500.0001 * 0.50 = 250.00005 -> $250.00
        var r500Plus = RateTierEvaluator.evaluate(snapshot, new BigDecimal("500.0001"), AS_OF);
        assertThat(r500Plus.tierBreakdowns().getFirst().tierOrder()).isEqualTo(3);
        assertThat(r500Plus.totalAmount()).isEqualByComparingTo("250.00");

        // REQ worked example: Q = 600 -> Tier 3 (500, INF): 600 * 0.50 = $300.00
        var r600 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("600"), AS_OF);
        assertThat(r600.tierBreakdowns().getFirst().tierOrder()).isEqualTo(3);
        assertThat(r600.totalAmount()).isEqualByComparingTo("300.00");
        assertThat(r600.effectiveUnitRate()).isEqualByComparingTo("0.5000");
    }

    @Test
    void stairstepBoundaryAndWorkedExampleParity() {
        var snapshot = new RateTierEvaluator.ScheduleSnapshot(
                "sched-stair-1", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.STAIRSTEP, "CALL", VALID_FROM, null,
                List.of(
                        new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ZERO, new BigDecimal("50.00")),
                        new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), new BigDecimal("500"), BigDecimal.ZERO, new BigDecimal("200.00")),
                        new RateTierEvaluator.TierSpec(3, new BigDecimal("500"), null, BigDecimal.ZERO, new BigDecimal("450.00"))
                ));

        // REQ worked example: Q = 0 -> Tier 1 [0, 100] = $50.00
        var r0 = RateTierEvaluator.evaluate(snapshot, BigDecimal.ZERO, AS_OF);
        assertThat(r0.tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);
        assertThat(r0.totalAmount()).isEqualByComparingTo("50.00");
        assertThat(r0.effectiveUnitRate()).isEqualByComparingTo("0.0000");

        // Q = 100 -> Tier 1 [0, 100] = $50.00
        var r100 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100"), AS_OF);
        assertThat(r100.tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);
        assertThat(r100.totalAmount()).isEqualByComparingTo("50.00");

        // Q = 100.0001 -> Tier 2 (100, 500] = $200.00
        var r100Plus = RateTierEvaluator.evaluate(snapshot, new BigDecimal("100.0001"), AS_OF);
        assertThat(r100Plus.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(r100Plus.totalAmount()).isEqualByComparingTo("200.00");

        // REQ worked example: Q = 250 -> Tier 2 (100, 500] = $200.00
        var r250 = RateTierEvaluator.evaluate(snapshot, new BigDecimal("250"), AS_OF);
        assertThat(r250.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(r250.totalAmount()).isEqualByComparingTo("200.00");

        // Q = 500 -> Tier 2 (100, 500] = $200.00; Q = 500.0001 -> Tier 3 (500, INF) = $450.00
        assertThat(RateTierEvaluator.evaluate(snapshot, new BigDecimal("500"), AS_OF).totalAmount())
                .isEqualByComparingTo("200.00");
        assertThat(RateTierEvaluator.evaluate(snapshot, new BigDecimal("500.0001"), AS_OF).totalAmount())
                .isEqualByComparingTo("450.00");
    }

    @Test
    void boundedTopTierAcceptsExactUpperBoundAndRejectsExcessWith400InvalidUsageQuantity() {
        var bounded = new RateTierEvaluator.ScheduleSnapshot(
                "sched-bounded", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.VOLUME, "CALL", VALID_FROM, null,
                List.of(
                        new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("1.0000"), BigDecimal.ZERO),
                        new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), new BigDecimal("500"), new BigDecimal("0.8000"), BigDecimal.ZERO)
                ));

        // Q == U_n (500) is accepted inside Tier 2 (100, 500]
        var atCap = RateTierEvaluator.evaluate(bounded, new BigDecimal("500"), AS_OF);
        assertThat(atCap.tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(atCap.totalAmount()).isEqualByComparingTo("400.00");

        // Q > U_n (500.0001) fails closed with HTTP 400 INVALID_USAGE_QUANTITY
        assertThatThrownBy(() -> RateTierEvaluator.evaluate(bounded, new BigDecimal("500.0001"), AS_OF))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_QUANTITY_CODE);
                });
    }

    @Test
    void enforcesHalfUpScale4AndScale2RoundingAndDeterministicReplayAcrossTierOrderings() {
        // Half-up tie check: 1 * 0.0050 = 0.005 -> rounds HALF_UP to 0.01; effectiveUnitRate = 0.01 / 1 = 0.0100
        var tieSnapshot = new RateTierEvaluator.ScheduleSnapshot(
                "sched-round", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.VOLUME, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null, new BigDecimal("0.0050"), BigDecimal.ZERO)));
        var tieResult = RateTierEvaluator.evaluate(tieSnapshot, BigDecimal.ONE, AS_OF);
        assertThat(tieResult.totalAmount()).isEqualTo(new BigDecimal("0.01"));
        assertThat(tieResult.totalAmount().scale()).isEqualTo(2);
        assertThat(tieResult.effectiveUnitRate()).isEqualTo(new BigDecimal("0.0100"));
        assertThat(tieResult.effectiveUnitRate().scale()).isEqualTo(4);

        // Reordered input tier lists produce byte-identical totals, breakdowns, and 64-hex SHA-256 traceDigest
        var ordered = standardThreeTierSnapshot(RateTierModel.GRADUATED);
        var shuffledTiers = List.of(ordered.tiers().get(2), ordered.tiers().get(0), ordered.tiers().get(1));
        var reordered = new RateTierEvaluator.ScheduleSnapshot(
                ordered.scheduleUuid(), ordered.scheduleVersion(), ordered.tenantId(),
                ordered.productExternalId(), ordered.metricCode(), ordered.currencyCode(),
                ordered.tierModel(), ordered.unitOfMeasure(), ordered.validFrom(), ordered.validTo(),
                shuffledTiers);

        var run1 = RateTierEvaluator.evaluate(ordered, new BigDecimal("600"), AS_OF);
        var run2 = RateTierEvaluator.evaluate(ordered, new BigDecimal("600"), AS_OF);
        var runReordered = RateTierEvaluator.evaluate(reordered, new BigDecimal("600"), AS_OF);

        assertThat(run1.traceDigest()).matches("[0-9a-f]{64}");
        assertThat(run2.traceDigest()).isEqualTo(run1.traceDigest());
        assertThat(runReordered.traceDigest()).isEqualTo(run1.traceDigest());
        assertThat(runReordered.totalAmount()).isEqualTo(run1.totalAmount());
        assertThat(runReordered.tierBreakdowns()).isEqualTo(run1.tierBreakdowns());

        // Different quantity produces a distinct digest
        var differentQty = RateTierEvaluator.evaluate(ordered, new BigDecimal("601"), AS_OF);
        assertThat(differentQty.traceDigest()).isNotEqualTo(run1.traceDigest());
    }

    @Test
    void drg1024AcUt1Through7ExactFixturesBoundariesValidationAndHundredReplayDeterminism() {
        List<RateTierEvaluator.TierSpec> perUnitTiers = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("1000"),
                        new BigDecimal("0.1000"), BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("1000"), new BigDecimal("5000"),
                        new BigDecimal("0.0800"), BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(3, new BigDecimal("5000"), null,
                        new BigDecimal("0.0500"), BigDecimal.ZERO));

        List<RateTierEvaluator.TierSpec> stairstepTiers = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("1000"),
                        BigDecimal.ZERO, new BigDecimal("50.00")),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("1000"), new BigDecimal("5000"),
                        BigDecimal.ZERO, new BigDecimal("150.00")),
                new RateTierEvaluator.TierSpec(3, new BigDecimal("5000"), null,
                        BigDecimal.ZERO, new BigDecimal("250.00")));

        var graduated = new RateTierEvaluator.ScheduleSnapshot(
                "sched-drg1024-grad", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, perUnitTiers);
        var volume = new RateTierEvaluator.ScheduleSnapshot(
                "sched-drg1024-vol", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.VOLUME, "CALL", VALID_FROM, null, perUnitTiers);
        var stairstep = new RateTierEvaluator.ScheduleSnapshot(
                "sched-drg1024-stair", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.STAIRSTEP, "CALL", VALID_FROM, null, stairstepTiers);

        // AC-UT-1: GRADUATED 6500 -> 1000*0.10 + 4000*0.08 + 1500*0.05 = 495.00
        var grad6500 = RateTierEvaluator.evaluate(graduated, new BigDecimal("6500"), AS_OF);
        assertThat(grad6500.totalAmount()).isEqualTo(new BigDecimal("495.00"));
        assertThat(grad6500.tierBreakdowns()).hasSize(3);

        // AC-UT-2: VOLUME 6500 -> 6500*0.05 = 325.00
        var vol6500 = RateTierEvaluator.evaluate(volume, new BigDecimal("6500"), AS_OF);
        assertThat(vol6500.totalAmount()).isEqualTo(new BigDecimal("325.00"));
        assertThat(vol6500.tierBreakdowns()).singleElement()
                .satisfies(b -> assertThat(b.tierOrder()).isEqualTo(3));

        // AC-UT-3: STAIRSTEP 6500 -> Tier 3 flat 250.00
        var stair6500 = RateTierEvaluator.evaluate(stairstep, new BigDecimal("6500"), AS_OF);
        assertThat(stair6500.totalAmount()).isEqualTo(new BigDecimal("250.00"));
        assertThat(stair6500.tierBreakdowns()).singleElement()
                .satisfies(b -> assertThat(b.tierOrder()).isEqualTo(3));

        // AC-UT-4/5: Exact boundary 1000 stays in Tier 1 [0, 1000]; 1000.0001 enters Tier 2 (1000, 5000]
        assertThat(RateTierEvaluator.evaluate(graduated, new BigDecimal("1000"), AS_OF).tierBreakdowns()).hasSize(1);
        assertThat(RateTierEvaluator.evaluate(graduated, new BigDecimal("1000.0001"), AS_OF).tierBreakdowns()).hasSize(2);
        assertThat(RateTierEvaluator.evaluate(volume, new BigDecimal("1000"), AS_OF)
                .tierBreakdowns().getFirst().tierOrder()).isEqualTo(1);
        assertThat(RateTierEvaluator.evaluate(volume, new BigDecimal("1000.0001"), AS_OF)
                .tierBreakdowns().getFirst().tierOrder()).isEqualTo(2);
        assertThat(RateTierEvaluator.evaluate(stairstep, new BigDecimal("1000"), AS_OF).totalAmount())
                .isEqualTo(new BigDecimal("50.00"));
        assertThat(RateTierEvaluator.evaluate(stairstep, new BigDecimal("1000.0001"), AS_OF).totalAmount())
                .isEqualTo(new BigDecimal("150.00"));

        // AC-UT-6: INVALID_SCHEDULE rejected on gap
        List<RateTierEvaluator.TierSpec> gapped = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("1000"),
                        new BigDecimal("0.1000"), BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("1001"), null,
                        new BigDecimal("0.0800"), BigDecimal.ZERO));
        assertThatThrownBy(() -> RateTierEvaluator.validateAndNormalizeTiers(gapped))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_SCHEDULE_CODE);
                });

        // AC-UT-7: 100 replays produce identical totalAmount, breakdowns, and SHA-256 traceDigest
        for (int i = 0; i < 100; i++) {
            var replay = RateTierEvaluator.evaluate(graduated, new BigDecimal("6500"), AS_OF);
            assertThat(replay).isEqualTo(grad6500);
            assertThat(replay.traceDigest()).isEqualTo(grad6500.traceDigest());
        }
    }

    @Test
    @DisplayName("W66.1 (DRG-1024/1022 L6-R06 T15/T16): v1 per-tier scale-2 ($0.005+$0.005=$0.02), v2 ISO 4217 (JPY->3023, KWD->12.346), and fail-closed unsupported combos")
    void versionedRoundingV1PerTierAndV2IsoMinorUnitsAndUnsupportedCombosFailClosed() {
        // 1. T15 signed v1 per-tier scale-2 rounding: two $0.005 USD graduated slices round per-tier to $0.01 + $0.01 = $0.02
        //    (vs $0.01 if aggregated before rounding)
        var twoHalfCentTiers = List.of(
                new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("1"),
                        new BigDecimal("0.0050"), BigDecimal.ZERO),
                new RateTierEvaluator.TierSpec(2, new BigDecimal("1"), null,
                        new BigDecimal("0.0050"), BigDecimal.ZERO));
        var v1UsdDefault = new RateTierEvaluator.ScheduleSnapshot(
                "sched-t15-v1", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, twoHalfCentTiers);
        var v1Result = RateTierEvaluator.evaluate(v1UsdDefault, new BigDecimal("2"), AS_OF);
        assertThat(v1Result.roundingPolicyVersion()).isEqualTo(RateTierEvaluator.ROUNDING_POLICY_V1);
        assertThat(v1Result.tierBreakdowns()).extracting(RateTierBreakdownDto::tierAmount)
                .containsExactly(new BigDecimal("0.01"), new BigDecimal("0.01"));
        assertThat(v1Result.totalAmount()).isEqualTo(new BigDecimal("0.02"));

        // 2. T16 v2 ISO 4217 minor-unit rounding: JPY (0 minor units) 3023.4875 -> 3023
        var jpySchedule = new RateTierEvaluator.ScheduleSnapshot(
                "sched-t16-jpy", 1, "tenant-a", "PROD-API", "API_CALL", "JPY",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        new BigDecimal("3023.4875"), BigDecimal.ZERO)),
                RateTierEvaluator.ROUNDING_POLICY_V2);
        var jpyResult = RateTierEvaluator.evaluate(jpySchedule, BigDecimal.ONE, AS_OF);
        assertThat(jpyResult.roundingPolicyVersion()).isEqualTo(RateTierEvaluator.ROUNDING_POLICY_V2);
        assertThat(jpyResult.totalAmount()).isEqualTo(new BigDecimal("3023"));
        assertThat(jpyResult.totalAmount().scale()).isZero();

        // 3. T16 v2 ISO 4217 minor-unit rounding: KWD (3 minor units) 12.3456 -> 12.346 (graduated & stairstep flatFee)
        var kwdGraduated = new RateTierEvaluator.ScheduleSnapshot(
                "sched-t16-kwd", 1, "tenant-a", "PROD-API", "API_CALL", "KWD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        new BigDecimal("12.3456"), BigDecimal.ZERO)),
                RateTierEvaluator.ROUNDING_POLICY_V2);
        var kwdResult = RateTierEvaluator.evaluate(kwdGraduated, BigDecimal.ONE, AS_OF);
        assertThat(kwdResult.roundingPolicyVersion()).isEqualTo(RateTierEvaluator.ROUNDING_POLICY_V2);
        assertThat(kwdResult.totalAmount()).isEqualTo(new BigDecimal("12.346"));
        assertThat(kwdResult.totalAmount().scale()).isEqualTo(3);

        var kwdStairstep = new RateTierEvaluator.ScheduleSnapshot(
                "sched-t16-kwd-stair", 1, "tenant-a", "PROD-API", "API_CALL", "KWD",
                RateTierModel.STAIRSTEP, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        BigDecimal.ZERO, new BigDecimal("12.346"))),
                RateTierEvaluator.ROUNDING_POLICY_V2);
        var kwdStairResult = RateTierEvaluator.evaluate(kwdStairstep, BigDecimal.TEN, AS_OF);
        assertThat(kwdStairResult.totalAmount()).isEqualTo(new BigDecimal("12.346"));
        assertThat(kwdStairResult.totalAmount().scale()).isEqualTo(3);

        // 4. Persisted pre-V27 legacy v1 JPY/KWD schedules MUST still replay byte-for-byte with signed scale-2
        //    after V27 defaults them to v1, while creating NEW v1 schedules for non-scale-2 currencies fails closed!
        var legacyJpyV1 = new RateTierEvaluator.ScheduleSnapshot(
                "sched-legacy-jpy-v1", 1, "tenant-a", "PROD-API", "API_CALL", "JPY",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        new BigDecimal("3023.4875"), BigDecimal.ZERO)),
                RateTierEvaluator.ROUNDING_POLICY_V1);
        var legacyJpyReplay = RateTierEvaluator.evaluate(legacyJpyV1, BigDecimal.ONE, AS_OF);
        assertThat(legacyJpyReplay.roundingPolicyVersion()).isEqualTo(RateTierEvaluator.ROUNDING_POLICY_V1);
        assertThat(legacyJpyReplay.totalAmount()).isEqualTo(new BigDecimal("3023.49"));
        assertThat(legacyJpyReplay.totalAmount().scale()).isEqualTo(2);

        var legacyKwdV1 = new RateTierEvaluator.ScheduleSnapshot(
                "sched-legacy-kwd-v1", 1, "tenant-a", "PROD-API", "API_CALL", "KWD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null,
                List.of(new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, null,
                        new BigDecimal("12.3456"), BigDecimal.ZERO)),
                RateTierEvaluator.ROUNDING_POLICY_V1);
        var legacyKwdReplay = RateTierEvaluator.evaluate(legacyKwdV1, BigDecimal.ONE, AS_OF);
        assertThat(legacyKwdReplay.roundingPolicyVersion()).isEqualTo(RateTierEvaluator.ROUNDING_POLICY_V1);
        assertThat(legacyKwdReplay.totalAmount()).isEqualTo(new BigDecimal("12.35"));
        assertThat(legacyKwdReplay.totalAmount().scale()).isEqualTo(2);

        // New schedules under v1 with non-scale-2 currencies (JPY/KWD) fail closed
        for (String nonScale2 : List.of("JPY", "KWD")) {
            assertThatThrownBy(() -> RateTierEvaluator.resolveNewScheduleAmountScale(
                    nonScale2, RateTierEvaluator.ROUNDING_POLICY_V1))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_SCHEDULE_CODE);
                    });
        }

        // 5. Fail-closed unsupported version & unsupported v2 currency combinations
        var unknownVersion = new RateTierEvaluator.ScheduleSnapshot(
                "sched-bad-ver", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, twoHalfCentTiers, "v3");
        var blankVersion = new RateTierEvaluator.ScheduleSnapshot(
                "sched-blank-ver", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, twoHalfCentTiers, "   ");
        var unknownCurrencyV2 = new RateTierEvaluator.ScheduleSnapshot(
                "sched-bad-ccy", 1, "tenant-a", "PROD-API", "API_CALL", "ZZZ",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, twoHalfCentTiers,
                RateTierEvaluator.ROUNDING_POLICY_V2);
        var noMinorUnitV2 = new RateTierEvaluator.ScheduleSnapshot(
                "sched-bad-xau", 1, "tenant-a", "PROD-API", "API_CALL", "XAU",
                RateTierModel.GRADUATED, "CALL", VALID_FROM, null, twoHalfCentTiers,
                RateTierEvaluator.ROUNDING_POLICY_V2);

        for (var invalid : List.of(unknownVersion, blankVersion, unknownCurrencyV2, noMinorUnitV2)) {
            assertThatThrownBy(() -> RateTierEvaluator.evaluate(invalid, BigDecimal.ONE, AS_OF))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getErrorCode()).isEqualTo(RateTierEvaluator.INVALID_SCHEDULE_CODE);
                    });
        }
    }

    private static RateTierEvaluator.ScheduleSnapshot standardThreeTierSnapshot(RateTierModel model) {
        return new RateTierEvaluator.ScheduleSnapshot(
                "sched-parity-1", 1, "tenant-a", "PROD-API", "API_CALL", "USD",
                model, "CALL", VALID_FROM, null,
                List.of(
                        new RateTierEvaluator.TierSpec(1, BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("1.0000"), new BigDecimal("0.00")),
                        new RateTierEvaluator.TierSpec(2, new BigDecimal("100"), new BigDecimal("500"), new BigDecimal("0.7500"), new BigDecimal("10.00")),
                        new RateTierEvaluator.TierSpec(3, new BigDecimal("500"), null, new BigDecimal("0.5000"), new BigDecimal("0.00"))
                ));
    }
}
