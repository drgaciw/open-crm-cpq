package com.opencrm.contract.usage.rating;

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
 * Unit and deterministic replay tests for DRG-569 {@link CapacityTrueUpPolicyCalculator}.
 */
@Tag("unit")
class CapacityTrueUpPolicyCalculatorTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final LocalDate ASSESSMENT_DATE = LocalDate.of(2026, 12, 31);

    @Test
    void defaultsMatchDec013OwnerSignedOffPolicy() {
        TrueUpPolicyRule defaults = TrueUpPolicyRule.defaults(new BigDecimal("15.5"));

        assertThat(defaults.scope()).isEqualTo(TrueUpPolicyScope.DEFAULT);
        assertThat(defaults.aggregation()).isEqualTo(MeasurementAggregation.PEAK);
        assertThat(defaults.measurementWindowMonths()).isEqualTo(9);
        assertThat(defaults.tolerancePct()).isEqualByComparingTo("0.0000");
        assertThat(defaults.packSize()).isEqualByComparingTo("1.0000");
        assertThat(defaults.overageUnitRate()).isEqualByComparingTo("15.5000");
        assertThat(defaults.backdatingRule()).isEqualTo(BackdatingRule.NONE);
        assertThat(defaults.trueDownRule()).isEqualTo(TrueDownRule.NEVER);
        assertThat(defaults.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(defaults.overageMultiplier()).isNull();
        assertThat(defaults.listUnitRate()).isNull();
        assertThat(defaults.annualMaintenanceRate()).isNull();
        assertThat(defaults.wholeUnitRounding()).isTrue();
    }

    @Test
    void fiveRungHierarchyPrecedenceSelectsHighestScopeRegardlessOfInputOrder() {
        TrueUpPolicyRule defaultRule = rule(TrueUpPolicyScope.DEFAULT, MeasurementAggregation.PEAK, 9, "0", "1", "10");
        TrueUpPolicyRule accountRule = rule(TrueUpPolicyScope.ACCOUNT, MeasurementAggregation.AVERAGE, 9, "5", "5", "20");
        TrueUpPolicyRule agreementRule = rule(TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.SUM, 6, "5", "5", "30");
        TrueUpPolicyRule lineRule = rule(TrueUpPolicyScope.LINE, MeasurementAggregation.PEAK, 9, "2", "10", "40");
        TrueUpPolicyRule clauseRule = rule(TrueUpPolicyScope.CLAUSE, MeasurementAggregation.PEAK, 9, "0", "10", "50");

        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRule, accountRule, clauseRule, agreementRule, lineRule)).scope())
                .isEqualTo(TrueUpPolicyScope.CLAUSE);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRule, accountRule, agreementRule, lineRule)).scope())
                .isEqualTo(TrueUpPolicyScope.LINE);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRule, accountRule, agreementRule)).scope())
                .isEqualTo(TrueUpPolicyScope.AGREEMENT);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRule, accountRule)).scope())
                .isEqualTo(TrueUpPolicyScope.ACCOUNT);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(List.of()).scope())
                .isEqualTo(TrueUpPolicyScope.DEFAULT);
    }

    @Test
    void rollingNineMonthWindowAndPeakAverageSumAggregationsWorkDeterministically() {
        // Assessment date 2026-12-31, 9-month rolling window starts 2026-03-31 00:00Z
        List<UsageObservation> observations = List.of(
                // Too old (before 2026-03-31) -> excluded
                obs("00000000-0000-4000-8000-000000000001", "999", "2026-02-01T00:00:00Z", "2026-03-01T00:00:00Z"),
                // Inside window
                obs("00000000-0000-4000-8000-000000000002", "100", "2026-04-01T00:00:00Z", "2026-04-30T00:00:00Z"),
                obs("00000000-0000-4000-8000-000000000003", "150", "2026-08-01T00:00:00Z", "2026-08-31T00:00:00Z"),
                obs("00000000-0000-4000-8000-000000000004", "110", "2026-12-01T00:00:00Z", "2026-12-31T23:59:59Z"),
                // After assessment date -> excluded
                obs("00000000-0000-4000-8000-000000000005", "888", "2027-01-01T00:00:00Z", "2027-01-31T00:00:00Z")
        );

        CapacityTrueUpResult peak = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                observations, List.of(rule(TrueUpPolicyScope.DEFAULT, MeasurementAggregation.PEAK, 9, "0", "1", "10")),
                false));
        assertThat(peak.measuredUsage()).isEqualByComparingTo("150.0000");
        assertThat(peak.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(peak.trueUpAmount()).isEqualByComparingTo("500.00");

        CapacityTrueUpResult avg = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                observations, List.of(rule(TrueUpPolicyScope.LINE, MeasurementAggregation.AVERAGE, 9, "0", "1", "10")),
                false));
        // (100 + 150 + 110) / 3 = 120.0000
        assertThat(avg.measuredUsage()).isEqualByComparingTo("120.0000");
        assertThat(avg.trueUpAmount()).isEqualByComparingTo("200.00");

        CapacityTrueUpResult sum = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                observations, List.of(rule(TrueUpPolicyScope.CLAUSE, MeasurementAggregation.SUM, 9, "0", "1", "10")),
                false));
        // 100 + 150 + 110 = 360.0000 -> exceedance 260
        assertThat(sum.measuredUsage()).isEqualByComparingTo("360.0000");
        assertThat(sum.rawExceedance()).isEqualByComparingTo("260.0000");
        assertThat(sum.trueUpAmount()).isEqualByComparingTo("2600.00");
    }

    @Test
    void toleranceBandAndCeilingPackRoundingAndTrueDownNeverBehaveExactly() {
        // 10% tolerance on entitlement 100 -> toleranceThreshold = 110.0000, packSize = 10, rate = 25.00
        TrueUpPolicyRule policy = rule(TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK, 9, "10", "10", "25");

        // Under entitlement (80 <= 100) -> NO_EXCEEDANCE, trueUpAmount = 0.00 (no negative credit)
        CapacityTrueUpResult under = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(obs("00000000-0000-4000-8000-000000000010", "80", "2026-10-01T00:00:00Z", "2026-10-31T00:00:00Z")),
                List.of(policy), false));
        assertThat(under.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(under.rawExceedance()).isEqualByComparingTo("0.0000");
        assertThat(under.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(under.trueUpAmount()).isEqualByComparingTo("0.00");
        assertThat(under.trueDownRule()).isEqualTo(TrueDownRule.NEVER);

        // Within tolerance (110 <= 110) -> WITHIN_TOLERANCE, rawExceedance = 10.0000, trueUpAmount = 0.00
        CapacityTrueUpResult within = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(obs("00000000-0000-4000-8000-000000000011", "110", "2026-10-01T00:00:00Z", "2026-10-31T00:00:00Z")),
                List.of(policy), false));
        assertThat(within.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(within.toleranceThreshold()).isEqualByComparingTo("110.0000");
        assertThat(within.rawExceedance()).isEqualByComparingTo("10.0000");
        assertThat(within.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(within.trueUpAmount()).isEqualByComparingTo("0.00");

        // Above tolerance (110.0001 > 110) -> rawExceedance = 10.0001 -> ceil(10.0001 / 10) * 10 = 20.0000 -> 20 * 25 = 500.00
        CapacityTrueUpResult exceeded = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(obs("00000000-0000-4000-8000-000000000012", "110.0001", "2026-10-01T00:00:00Z", "2026-10-31T00:00:00Z")),
                List.of(policy), false));
        assertThat(exceeded.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(exceeded.rawExceedance()).isEqualByComparingTo("10.0001");
        assertThat(exceeded.roundedOverageUnits()).isEqualByComparingTo("20.0000");
        assertThat(exceeded.trueUpAmount()).isEqualByComparingTo("500.00");
    }

    @Test
    void frozenSnapshotReturnsFrozenSkippedWithZeroTrueUpAmount() {
        TrueUpPolicyRule policy = rule(TrueUpPolicyScope.CLAUSE, MeasurementAggregation.PEAK, 9, "0", "5", "100");
        CapacityTrueUpResult frozen = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("50"), ASSESSMENT_DATE,
                List.of(obs("00000000-0000-4000-8000-000000000020", "200", "2026-11-01T00:00:00Z", "2026-11-30T00:00:00Z")),
                List.of(policy), true));

        assertThat(frozen.outcome()).isEqualTo(TrueUpOutcome.FROZEN_SKIPPED);
        assertThat(frozen.measuredUsage()).isEqualByComparingTo("200.0000");
        assertThat(frozen.rawExceedance()).isEqualByComparingTo("0.0000");
        assertThat(frozen.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(frozen.trueUpAmount()).isEqualByComparingTo("0.00");
        assertThat(frozen.traceDigest()).matches("[0-9a-f]{64}");
    }

    @Test
    void traceDigestIsOrderIndependentAcrossObservationsAndPolicies() {
        UsageObservation a = obs("00000000-0000-4000-8000-000000000101", "115", "2026-06-01T00:00:00Z", "2026-06-30T00:00:00Z");
        UsageObservation b = obs("00000000-0000-4000-8000-000000000102", "130", "2026-09-01T00:00:00Z", "2026-09-30T00:00:00Z");
        TrueUpPolicyRule p1 = rule(TrueUpPolicyScope.ACCOUNT, MeasurementAggregation.PEAK, 9, "5", "5", "20");
        TrueUpPolicyRule p2 = rule(TrueUpPolicyScope.LINE, MeasurementAggregation.PEAK, 9, "0", "5", "25");

        CapacityTrueUpResult r1 = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(a, b), List.of(p1, p2), false));
        CapacityTrueUpResult r2 = CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(b, a), List.of(p2, p1), false));

        assertThat(r2.winningScope()).isEqualTo(TrueUpPolicyScope.LINE);
        assertThat(r2.trueUpAmount()).isEqualByComparingTo(r1.trueUpAmount());
        assertThat(r2.traceDigest()).isEqualTo(r1.traceDigest());
        assertThat(r1.traceDigest()).matches("[0-9a-f]{64}");
    }

    @Test
    void rejectsInvalidPolicyOrEntitlementInputs() {
        TrueUpPolicyRule zeroPack = rule(TrueUpPolicyScope.DEFAULT, MeasurementAggregation.PEAK, 9, "0", "0", "10");
        assertThatThrownBy(() -> CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("100"), ASSESSMENT_DATE,
                List.of(), List.of(zeroPack), false)))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_POLICY);
                });

        assertThatThrownBy(() -> CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("-1"), ASSESSMENT_DATE,
                List.of(), List.of(), false)))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_QUANTITY);
                });

        TrueUpPolicyRule negativeMaintenance = new TrueUpPolicyRule(
                UUID.randomUUID(), 1, TrueUpPolicyScope.CLAUSE, MeasurementAggregation.PEAK, 9,
                BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("2500"),
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, new BigDecimal("-10"), Boolean.TRUE);
        assertThatThrownBy(() -> CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-1", "CTR-1", "CORE", "USD", new BigDecimal("64"), ASSESSMENT_DATE,
                List.of(), List.of(negativeMaintenance), false)))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_POLICY);
                });
    }

    @Test
    void backwardCompatible17ArgResultConstructorDefaultsWave11Fields() {
        CapacityTrueUpResult legacy = new CapacityTrueUpResult(
                TrueUpOutcome.TRUE_UP_REQUIRED,
                TrueUpPolicyScope.DEFAULT,
                null,
                1,
                MeasurementAggregation.PEAK,
                new BigDecimal("80.0000"),
                new BigDecimal("64.0000"),
                new BigDecimal("64.0000"),
                new BigDecimal("16.0000"),
                new BigDecimal("16.0000"),
                new BigDecimal("1.0000"),
                new BigDecimal("2500.0000"),
                new BigDecimal("40000.00"),
                "USD",
                BackdatingRule.NONE,
                TrueDownRule.NEVER,
                "0".repeat(64));

        assertThat(legacy.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(legacy.overageMultiplier()).isNull();
        assertThat(legacy.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(legacy.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(legacy.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(legacy.carryForwardShortfall()).isEqualByComparingTo("0.0000");
    }

    private static TrueUpPolicyRule rule(
            TrueUpPolicyScope scope,
            MeasurementAggregation aggregation,
            int windowMonths,
            String tolerancePct,
            String packSize,
            String overageRate) {
        return new TrueUpPolicyRule(
                UUID.nameUUIDFromBytes((scope.name() + "-" + aggregation.name()).getBytes()),
                1,
                scope,
                aggregation,
                windowMonths,
                new BigDecimal(tolerancePct),
                new BigDecimal(packSize),
                new BigDecimal(overageRate),
                BackdatingRule.NONE,
                TrueDownRule.NEVER);
    }

    private static UsageObservation obs(String uuid, String qty, String start, String end) {
        return new UsageObservation(
                UUID.fromString(uuid), new BigDecimal(qty), Instant.parse(start), Instant.parse(end), false);
    }
}
