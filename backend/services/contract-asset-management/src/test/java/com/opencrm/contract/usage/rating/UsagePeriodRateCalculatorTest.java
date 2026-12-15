package com.opencrm.contract.usage.rating;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit and deterministic replay tests for DRG-471 {@link UsagePeriodRateCalculator},
 * proving parity with DRG-337 ({@code REQ-usage-tier-rating.md}).
 */
@Tag("unit")
class UsagePeriodRateCalculatorTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final LocalDate PERIOD_START = LocalDate.of(2026, 6, 1);
    private static final LocalDate PERIOD_END = LocalDate.of(2026, 6, 30);

    @Test
    void graduatedRatesMarginalSlicesMatchingReqWorkedExampleAndBoundaries() {
        PinnedRateSchedule schedule = threeTierSchedule(UsageTierModel.GRADUATED);

        // REQ worked example: Q = 600 -> 100*1 + (400*0.75 + 10) + 100*0.5 = 460.00
        UsageRatingResult r600 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000001", "250", "2026-06-05T00:00:00Z", "2026-06-06T00:00:00Z", false),
                obs("00000000-0000-4000-8000-000000000002", "350", "2026-06-15T00:00:00Z", "2026-06-16T00:00:00Z", false)
        ), false, false));

        assertThat(r600.totalQuantity()).isEqualByComparingTo("600.0000");
        assertThat(r600.includedRecordCount()).isEqualTo(2);
        assertThat(r600.excludedLateCount()).isZero();
        assertThat(r600.ratedAmount()).isEqualByComparingTo("460.00");
        assertThat(r600.effectiveUnitRate()).isEqualByComparingTo("0.7667");
        assertThat(r600.slices()).hasSize(3);
        assertThat(r600.slices().get(0).tierAmount()).isEqualByComparingTo("100.00");
        assertThat(r600.slices().get(1).tierAmount()).isEqualByComparingTo("310.00");
        assertThat(r600.slices().get(2).tierAmount()).isEqualByComparingTo("50.00");
        assertThat(r600.traceDigest()).matches("[0-9a-f]{64}");

        // Exact boundary Q = 100 -> Tier 1 only = 100.00
        UsageRatingResult r100 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000003", "100", "2026-06-05T00:00:00Z", "2026-06-06T00:00:00Z", false)
        ), false, false));
        assertThat(r100.ratedAmount()).isEqualByComparingTo("100.00");
        assertThat(r100.slices()).hasSize(1);

        // Zero usage -> 0.00, effectiveUnitRate 0.0000, 0 slices
        UsageRatingResult r0 = UsagePeriodRateCalculator.rate(input(schedule, List.of(), false, false));
        assertThat(r0.totalQuantity()).isEqualByComparingTo("0.0000");
        assertThat(r0.ratedAmount()).isEqualByComparingTo("0.00");
        assertThat(r0.effectiveUnitRate()).isEqualByComparingTo("0.0000");
        assertThat(r0.slices()).isEmpty();
    }

    @Test
    void volumeRatesAllUnitsAtMatchingBracketWithExactBoundaries() {
        PinnedRateSchedule schedule = threeTierSchedule(UsageTierModel.VOLUME);

        // Q = 600 -> Tier 3 (0.5000 + 0.00) = 300.00
        UsageRatingResult r600 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000010", "600", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(r600.ratedAmount()).isEqualByComparingTo("300.00");
        assertThat(r600.effectiveUnitRate()).isEqualByComparingTo("0.5000");
        assertThat(r600.slices()).hasSize(1);
        assertThat(r600.slices().getFirst().tierOrder()).isEqualTo(3);

        // Q = 250 -> Tier 2 (250 * 0.7500 + 10.00) = 197.50
        UsageRatingResult r250 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000011", "250", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(r250.ratedAmount()).isEqualByComparingTo("197.50");
        assertThat(r250.slices().getFirst().tierOrder()).isEqualTo(2);

        // Boundary Q = 100 stays in Tier 1 [0, 100]; Q = 100.0001 moves to Tier 2 (100, 500]
        UsageRatingResult r100 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000012", "100", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(r100.slices().getFirst().tierOrder()).isEqualTo(1);
        assertThat(r100.ratedAmount()).isEqualByComparingTo("100.00");

        UsageRatingResult r100Plus = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000013", "100.0001", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(r100Plus.slices().getFirst().tierOrder()).isEqualTo(2);
    }

    @Test
    void stairstepReturnsFlatBracketFeeIncludingZeroUsage() {
        PinnedRateSchedule schedule = new PinnedRateSchedule(
                "sched-stair-1", 2, "API_CALL", "USD", UsageTierModel.STAIRSTEP,
                List.of(
                        new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ZERO, new BigDecimal("50.00")),
                        new PinnedRateTier(2, new BigDecimal("100"), new BigDecimal("500"), BigDecimal.ZERO, new BigDecimal("200.00")),
                        new PinnedRateTier(3, new BigDecimal("500"), null, BigDecimal.ZERO, new BigDecimal("450.00"))
                ));

        UsageRatingResult r0 = UsagePeriodRateCalculator.rate(input(schedule, List.of(), false, false));
        assertThat(r0.ratedAmount()).isEqualByComparingTo("50.00");
        assertThat(r0.effectiveUnitRate()).isEqualByComparingTo("0.0000");
        assertThat(r0.slices().getFirst().unitRate()).isEqualByComparingTo("0.0000");

        UsageRatingResult r250 = UsagePeriodRateCalculator.rate(input(schedule, List.of(
                obs("00000000-0000-4000-8000-000000000020", "250", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(r250.ratedAmount()).isEqualByComparingTo("200.00");
        assertThat(r250.effectiveUnitRate()).isEqualByComparingTo("0.8000");
        assertThat(r250.slices().getFirst().tierOrder()).isEqualTo(2);
    }

    @Test
    void frozenPeriodThrows409PeriodFrozen() {
        PinnedRateSchedule schedule = threeTierSchedule(UsageTierModel.GRADUATED);
        UsageRatingInput frozen = input(schedule, List.of(), true, false);

        assertThatThrownBy(() -> UsagePeriodRateCalculator.rate(frozen))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.PERIOD_FROZEN);
                });
    }

    @Test
    void windowFilteringAndLateArrivalExclusionAreExact() {
        PinnedRateSchedule schedule = threeTierSchedule(UsageTierModel.GRADUATED);
        List<UsageObservation> observations = List.of(
                // Before period -> ignored
                obs("00000000-0000-4000-8000-000000000030", "999", "2026-05-01T00:00:00Z", "2026-06-01T00:00:00Z", false),
                // Inside period, on-time -> included
                obs("00000000-0000-4000-8000-000000000031", "40", "2026-06-01T00:00:00Z", "2026-06-02T00:00:00Z", false),
                // Inside period, late -> excluded when includeLateArrivals=false
                obs("00000000-0000-4000-8000-000000000032", "30", "2026-06-29T12:00:00Z", "2026-06-30T23:59:59Z", true),
                // After period -> ignored
                obs("00000000-0000-4000-8000-000000000033", "888", "2026-07-01T00:00:00Z", "2026-07-02T00:00:00Z", true)
        );

        UsageRatingResult excluded = UsagePeriodRateCalculator.rate(input(schedule, observations, false, false));
        assertThat(excluded.totalQuantity()).isEqualByComparingTo("40.0000");
        assertThat(excluded.includedRecordCount()).isEqualTo(1);
        assertThat(excluded.excludedLateCount()).isEqualTo(1);
        assertThat(excluded.ratedAmount()).isEqualByComparingTo("40.00");

        UsageRatingResult included = UsagePeriodRateCalculator.rate(input(schedule, observations, false, true));
        assertThat(included.totalQuantity()).isEqualByComparingTo("70.0000");
        assertThat(included.includedRecordCount()).isEqualTo(2);
        assertThat(included.excludedLateCount()).isZero();
        assertThat(included.ratedAmount()).isEqualByComparingTo("70.00");
        assertThat(included.traceDigest()).isNotEqualTo(excluded.traceDigest());
    }

    @Test
    void traceDigestIsOrderIndependentAcrossObservationPermutations() {
        PinnedRateSchedule schedule = threeTierSchedule(UsageTierModel.GRADUATED);
        UsageObservation a = obs("00000000-0000-4000-8000-000000000101", "125.125", "2026-06-02T00:00:00Z", "2026-06-03T00:00:00Z", false);
        UsageObservation b = obs("00000000-0000-4000-8000-000000000102", "200.5", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false);
        UsageObservation c = obs("00000000-0000-4000-8000-000000000103", "74.375", "2026-06-20T00:00:00Z", "2026-06-21T00:00:00Z", false);

        UsageRatingResult first = UsagePeriodRateCalculator.rate(input(schedule, List.of(a, b, c), false, false));
        UsageRatingResult reversed = UsagePeriodRateCalculator.rate(input(schedule, List.of(c, a, b), false, false));

        assertThat(reversed.totalQuantity()).isEqualByComparingTo(first.totalQuantity());
        assertThat(reversed.ratedAmount()).isEqualByComparingTo(first.ratedAmount());
        assertThat(reversed.slices()).isEqualTo(first.slices());
        assertThat(reversed.traceDigest()).isEqualTo(first.traceDigest());
        assertThat(first.traceDigest()).matches("[0-9a-f]{64}");
    }

    @Test
    void rejectsInvalidGappedUnboundedAndExceededSchedules() {
        // Non-zero origin
        PinnedRateSchedule nonZeroOrigin = new PinnedRateSchedule("s", 1, "API_CALL", "USD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ONE, null, BigDecimal.ONE, BigDecimal.ZERO)));
        assertInvalid(input(nonZeroOrigin, List.of(), false, false), UsageRatingException.INVALID_SCHEDULE);

        // Gap between tier 1 and tier 2
        PinnedRateSchedule gapped = new PinnedRateSchedule("s", 1, "API_CALL", "USD", UsageTierModel.GRADUATED,
                List.of(
                        new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO),
                        new PinnedRateTier(2, new BigDecimal("101"), null, BigDecimal.ONE, BigDecimal.ZERO)
                ));
        assertInvalid(input(gapped, List.of(), false, false), UsageRatingException.INVALID_SCHEDULE);

        // Unbounded tier before final tier
        PinnedRateSchedule earlyUnbounded = new PinnedRateSchedule("s", 1, "API_CALL", "USD", UsageTierModel.GRADUATED,
                List.of(
                        new PinnedRateTier(1, BigDecimal.ZERO, null, BigDecimal.ONE, BigDecimal.ZERO),
                        new PinnedRateTier(2, new BigDecimal("100"), null, BigDecimal.ONE, BigDecimal.ZERO)
                ));
        assertInvalid(input(earlyUnbounded, List.of(), false, false), UsageRatingException.INVALID_SCHEDULE);

        // Exceeds bounded top tier
        PinnedRateSchedule bounded = new PinnedRateSchedule("s", 1, "API_CALL", "USD", UsageTierModel.VOLUME,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("100"), BigDecimal.ONE, BigDecimal.ZERO)));
        assertInvalid(input(bounded, List.of(
                obs("00000000-0000-4000-8000-000000000201", "101", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false), UsageRatingException.INVALID_QUANTITY);
    }

    @Test
    void drg1024WorkedExamplesBoundaryAnd100ReplayDeterminism() {
        List<PinnedRateTier> graduatedAndVolumeTiers = List.of(
                new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("1000"), new BigDecimal("0.1000"), BigDecimal.ZERO),
                new PinnedRateTier(2, new BigDecimal("1000"), new BigDecimal("5000"), new BigDecimal("0.0800"), BigDecimal.ZERO),
                new PinnedRateTier(3, new BigDecimal("5000"), null, new BigDecimal("0.0500"), BigDecimal.ZERO)
        );
        List<PinnedRateTier> stairstepTiers = List.of(
                new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("1000"), BigDecimal.ZERO, new BigDecimal("50.00")),
                new PinnedRateTier(2, new BigDecimal("1000"), new BigDecimal("5000"), BigDecimal.ZERO, new BigDecimal("150.00")),
                new PinnedRateTier(3, new BigDecimal("5000"), null, BigDecimal.ZERO, new BigDecimal("250.00"))
        );

        UsageObservation q6500 = obs("00000000-0000-4000-8000-000000001024", "6500",
                "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false);

        PinnedRateSchedule grad = new PinnedRateSchedule("drg1024-grad", 1, "API_CALL", "USD",
                UsageTierModel.GRADUATED, graduatedAndVolumeTiers);
        UsageRatingResult gradResult = UsagePeriodRateCalculator.rate(input(grad, List.of(q6500), false, false));
        assertThat(gradResult.ratedAmount()).isEqualByComparingTo("495.00");

        PinnedRateSchedule vol = new PinnedRateSchedule("drg1024-vol", 1, "API_CALL", "USD",
                UsageTierModel.VOLUME, graduatedAndVolumeTiers);
        UsageRatingResult volResult = UsagePeriodRateCalculator.rate(input(vol, List.of(q6500), false, false));
        assertThat(volResult.ratedAmount()).isEqualByComparingTo("325.00");

        PinnedRateSchedule stair = new PinnedRateSchedule("drg1024-stair", 1, "API_CALL", "USD",
                UsageTierModel.STAIRSTEP, stairstepTiers);
        UsageRatingResult stairResult = UsagePeriodRateCalculator.rate(input(stair, List.of(q6500), false, false));
        assertThat(stairResult.ratedAmount()).isEqualByComparingTo("250.00");

        // Boundary 1000 stays in Tier 1; 1000.0001 crosses into Tier 2
        UsageRatingResult at1000 = UsagePeriodRateCalculator.rate(input(vol, List.of(
                obs("00000000-0000-4000-8000-000000001025", "1000", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        UsageRatingResult above1000 = UsagePeriodRateCalculator.rate(input(vol, List.of(
                obs("00000000-0000-4000-8000-000000001026", "1000.0001", "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false)
        ), false, false));
        assertThat(at1000.slices().getFirst().tierOrder()).isEqualTo(1);
        assertThat(above1000.slices().getFirst().tierOrder()).isEqualTo(2);

        // 100-replay determinism: identical ratedAmount & traceDigest on every replay
        for (int i = 0; i < 100; i++) {
            UsageRatingResult replay = UsagePeriodRateCalculator.rate(input(grad, List.of(q6500), false, false));
            assertThat(replay.ratedAmount()).isEqualByComparingTo(gradResult.ratedAmount());
            assertThat(replay.traceDigest()).isEqualTo(gradResult.traceDigest());
        }
    }

    @Test
    @DisplayName("W66.1 (DRG-1024/1022 L6-R06 T15/T16): CAM parity with pricing-service for v1 per-tier ($0.005+$0.005=$0.02), v2 ISO 4217 (JPY->3023, KWD->12.346), and unsupported combos fail closed")
    void versionedRoundingParityV1AndV2AndFailClosedUnsupportedCombos() {
        UsageObservation qty2 = obs("00000000-0000-4000-8000-000000002001", "2",
                "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false);
        UsageObservation qty1 = obs("00000000-0000-4000-8000-000000002002", "1",
                "2026-06-10T00:00:00Z", "2026-06-11T00:00:00Z", false);

        // 1. T15 signed v1 per-tier scale-2 rounding: two $0.005 USD slices -> $0.01 + $0.01 = $0.02
        List<PinnedRateTier> twoHalfCentTiers = List.of(
                new PinnedRateTier(1, BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("0.0050"), BigDecimal.ZERO),
                new PinnedRateTier(2, BigDecimal.ONE, null, new BigDecimal("0.0050"), BigDecimal.ZERO));
        PinnedRateSchedule v1Usd = new PinnedRateSchedule(
                "cam-t15-v1", 1, "API_CALL", "USD", UsageTierModel.GRADUATED, twoHalfCentTiers);
        UsageRatingResult v1Res = UsagePeriodRateCalculator.rate(input(v1Usd, List.of(qty2), false, false));
        assertThat(v1Res.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        assertThat(v1Res.slices()).extracting(RatedTierSlice::tierAmount)
                .containsExactly(new BigDecimal("0.01"), new BigDecimal("0.01"));
        assertThat(v1Res.ratedAmount()).isEqualTo(new BigDecimal("0.02"));

        // 2. T16 v2 JPY (0 minor units): 3023.4875 -> 3023
        PinnedRateSchedule v2Jpy = new PinnedRateSchedule(
                "cam-t16-jpy", 1, "API_CALL", "JPY", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("3023.4875"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        UsageRatingResult jpyRes = UsagePeriodRateCalculator.rate(input(v2Jpy, List.of(qty1), false, false));
        assertThat(jpyRes.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        assertThat(jpyRes.ratedAmount()).isEqualTo(new BigDecimal("3023"));
        assertThat(jpyRes.ratedAmount().scale()).isZero();

        // 3. T16 v2 KWD (3 minor units): 12.3456 -> 12.346 (graduated & stairstep)
        PinnedRateSchedule v2Kwd = new PinnedRateSchedule(
                "cam-t16-kwd", 1, "API_CALL", "KWD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        UsageRatingResult kwdRes = UsagePeriodRateCalculator.rate(input(v2Kwd, List.of(qty1), false, false));
        assertThat(kwdRes.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        assertThat(kwdRes.ratedAmount()).isEqualTo(new BigDecimal("12.346"));
        assertThat(kwdRes.ratedAmount().scale()).isEqualTo(3);

        PinnedRateSchedule v2KwdStair = new PinnedRateSchedule(
                "cam-t16-kwd-stair", 1, "API_CALL", "KWD", UsageTierModel.STAIRSTEP,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, BigDecimal.ZERO, new BigDecimal("12.346"))),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V2);
        UsageRatingResult kwdStairRes = UsagePeriodRateCalculator.rate(input(v2KwdStair, List.of(qty2), false, false));
        assertThat(kwdStairRes.ratedAmount()).isEqualTo(new BigDecimal("12.346"));
        assertThat(kwdStairRes.ratedAmount().scale()).isEqualTo(3);

        // 4. Persisted pre-V27/V1_46 legacy v1 JPY/KWD schedules MUST still replay with signed scale-2 parity
        PinnedRateSchedule legacyJpyV1 = new PinnedRateSchedule("legacy-jpy-v1", 1, "API_CALL", "JPY", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("3023.4875"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        UsageRatingResult legacyJpyRes = UsagePeriodRateCalculator.rate(input(legacyJpyV1, List.of(qty1), false, false));
        assertThat(legacyJpyRes.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        assertThat(legacyJpyRes.ratedAmount()).isEqualTo(new BigDecimal("3023.49"));
        assertThat(legacyJpyRes.ratedAmount().scale()).isEqualTo(2);

        PinnedRateSchedule legacyKwdV1 = new PinnedRateSchedule("legacy-kwd-v1", 1, "API_CALL", "KWD", UsageTierModel.GRADUATED,
                List.of(new PinnedRateTier(1, BigDecimal.ZERO, null, new BigDecimal("12.3456"), BigDecimal.ZERO)),
                UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        UsageRatingResult legacyKwdRes = UsagePeriodRateCalculator.rate(input(legacyKwdV1, List.of(qty1), false, false));
        assertThat(legacyKwdRes.roundingPolicyVersion()).isEqualTo(UsagePeriodRateCalculator.ROUNDING_POLICY_V1);
        assertThat(legacyKwdRes.ratedAmount()).isEqualTo(new BigDecimal("12.35"));
        assertThat(legacyKwdRes.ratedAmount().scale()).isEqualTo(2);

        // 5. Unsupported version & unsupported v2 currency combos fail closed 400 INVALID_USAGE_SCHEDULE
        assertInvalid(input(new PinnedRateSchedule("bad-ver", 1, "API_CALL", "USD", UsageTierModel.GRADUATED,
                twoHalfCentTiers, "v3"), List.of(qty1), false, false),
                UsageRatingException.INVALID_SCHEDULE);
        assertInvalid(input(new PinnedRateSchedule("blank-ver", 1, "API_CALL", "USD", UsageTierModel.GRADUATED,
                twoHalfCentTiers, "   "), List.of(qty1), false, false),
                UsageRatingException.INVALID_SCHEDULE);
        assertInvalid(input(new PinnedRateSchedule("bad-ccy", 1, "API_CALL", "ZZZ", UsageTierModel.GRADUATED,
                twoHalfCentTiers, UsagePeriodRateCalculator.ROUNDING_POLICY_V2), List.of(qty1), false, false),
                UsageRatingException.INVALID_SCHEDULE);
        assertInvalid(input(new PinnedRateSchedule("bad-xau", 1, "API_CALL", "XAU", UsageTierModel.GRADUATED,
                twoHalfCentTiers, UsagePeriodRateCalculator.ROUNDING_POLICY_V2), List.of(qty1), false, false),
                UsageRatingException.INVALID_SCHEDULE);
    }

    private static void assertInvalid(UsageRatingInput input, String expectedCode) {
        assertThatThrownBy(() -> UsagePeriodRateCalculator.rate(input))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(expectedCode);
                });
    }

    private static PinnedRateSchedule threeTierSchedule(UsageTierModel model) {
        return new PinnedRateSchedule(
                "sched-uuid-1", 1, "API_CALL", "USD", model,
                List.of(
                        new PinnedRateTier(1, BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("1.0000"), new BigDecimal("0.00")),
                        new PinnedRateTier(2, new BigDecimal("100"), new BigDecimal("500"), new BigDecimal("0.7500"), new BigDecimal("10.00")),
                        new PinnedRateTier(3, new BigDecimal("500"), null, new BigDecimal("0.5000"), new BigDecimal("0.00"))
                ));
    }

    private static UsageRatingInput input(
            PinnedRateSchedule schedule,
            List<UsageObservation> observations,
            boolean periodFrozen,
            boolean includeLateArrivals) {
        return new UsageRatingInput(
                TENANT, "SUB-1", "CTR-1", PERIOD_START, PERIOD_END,
                schedule, observations, periodFrozen, includeLateArrivals);
    }

    private static UsageObservation obs(String uuid, String qty, String start, String end, boolean late) {
        return new UsageObservation(
                UUID.fromString(uuid), new BigDecimal(qty), Instant.parse(start), Instant.parse(end), late);
    }
}
