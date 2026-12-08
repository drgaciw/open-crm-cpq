package com.opencrm.contract.usage.rating;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.contract.usage.persistence.EvaluateTrueUpRequest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-569 / DEC-016 Scenario 2 worked acceptance and edge-case tests for {@link CapacityTrueUpPolicyCalculator}.
 *
 * <p>Baseline Scenario 2 fixture: 64 committed cores, 9 monthly peaks
 * {@code [60, 62, 65, 68, 72, 74, 77, 80, 70]}, {@code $2,500/core} licence,
 * and {@code $500/core/year} annual maintenance.
 */
@Tag("unit")
class CapacityTrueUpScenario2Test {

    private static final UUID TENANT = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final LocalDate ASSESSMENT_DATE = LocalDate.of(2026, 12, 31);
    private static final BigDecimal ENTITLEMENT = new BigDecimal("64");
    private static final BigDecimal LICENCE_RATE = new BigDecimal("2500");
    private static final BigDecimal ANNUAL_MAINTENANCE_RATE = new BigDecimal("500");
    private static final int[] SCENARIO_2_PEAKS = {60, 62, 65, 68, 72, 74, 77, 80, 70};

    @Test
    void scenario2PeakReturns80CoresExcess16And40000LicenceCharge() {
        TrueUpPolicyRule policy = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);

        CapacityTrueUpResult result = evaluate(scenario2Observations(), List.of(policy), false);

        assertThat(result.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(result.measuredUsage()).isEqualByComparingTo("80.0000");
        assertThat(result.rawExceedance()).isEqualByComparingTo("16.0000");
        assertThat(result.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(result.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(result.overageUnitRate()).isEqualByComparingTo("2500.0000");
        assertThat(result.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(result.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(result.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(result.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(result.trueUpAmount()).isEqualByComparingTo("40000.00");
    }

    @Test
    void scenario2AverageDefaultWholeUnitRoundingRoundsTo70AndSupportsFractionalOverride() {
        // Default wholeUnitRounding = true (OQ8-A): 628 / 9 = 69.7778 -> 70.0000 -> excess 6 -> $15,000.00
        TrueUpPolicyRule wholeUnitPolicy = policy(
                MeasurementAggregation.AVERAGE, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, null);
        assertThat(wholeUnitPolicy.wholeUnitRounding()).isTrue();

        CapacityTrueUpResult whole = evaluate(scenario2Observations(), List.of(wholeUnitPolicy), false);
        assertThat(whole.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(whole.measuredUsage()).isEqualByComparingTo("70.0000");
        assertThat(whole.rawExceedance()).isEqualByComparingTo("6.0000");
        assertThat(whole.roundedOverageUnits()).isEqualByComparingTo("6.0000");
        assertThat(whole.licenceAmount()).isEqualByComparingTo("15000.00");
        assertThat(whole.trueUpAmount()).isEqualByComparingTo("15000.00");

        // Fractional override (wholeUnitRounding = false): 628 / 9 = 69.7778 -> rawExceedance 5.7778
        TrueUpPolicyRule fractionalPolicy = policy(
                MeasurementAggregation.AVERAGE, "0", "0.0001", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.FALSE);

        CapacityTrueUpResult fractional = evaluate(scenario2Observations(), List.of(fractionalPolicy), false);
        assertThat(fractional.measuredUsage()).isEqualByComparingTo("69.7778");
        assertThat(fractional.rawExceedance()).isEqualByComparingTo("5.7778");
        assertThat(fractional.roundedOverageUnits()).isEqualByComparingTo("5.7778");
        assertThat(fractional.licenceAmount()).isEqualByComparingTo("14444.50");
        assertThat(fractional.trueUpAmount()).isEqualByComparingTo("14444.50");
    }

    @Test
    void scenario2FivePercentToleranceGatesBothLicenceAndArrears() {
        // 5% tolerance on 64 cores = 67.2000
        TrueUpPolicyRule policy = policy(
                MeasurementAggregation.PEAK, "5", "1", LICENCE_RATE,
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, ANNUAL_MAINTENANCE_RATE, Boolean.TRUE);

        // Peak 66 <= 67.2000 -> WITHIN_TOLERANCE ($0 licence AND $0 arrears)
        List<UsageObservation> withinObs = List.of(
                monthlyObs(4, 62),
                monthlyObs(5, 65),
                monthlyObs(6, 66));
        CapacityTrueUpResult within = evaluate(withinObs, List.of(policy), false);
        assertThat(within.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(within.toleranceThreshold()).isEqualByComparingTo("67.2000");
        assertThat(within.rawExceedance()).isEqualByComparingTo("2.0000");
        assertThat(within.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(within.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(within.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(within.trueUpAmount()).isEqualByComparingTo("0.00");

        // Peak 80 > 67.2000 -> TRUE_UP_REQUIRED (16 excess cores, $40,000 licence)
        TrueUpPolicyRule noBackdate = policy(
                MeasurementAggregation.PEAK, "5", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);
        CapacityTrueUpResult breached = evaluate(scenario2Observations(), List.of(noBackdate), false);
        assertThat(breached.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(breached.toleranceThreshold()).isEqualByComparingTo("67.2000");
        assertThat(breached.rawExceedance()).isEqualByComparingTo("16.0000");
        assertThat(breached.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(breached.trueUpAmount()).isEqualByComparingTo("40000.00");
    }

    @Test
    void scenario2PackSize8RoundsRawExceedance13UpTo16() {
        // Peak 77 -> raw exceedance 13 -> ceil(13 / 8) * 8 = 16.0000
        TrueUpPolicyRule pack8Policy = policy(
                MeasurementAggregation.PEAK, "0", "8", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);

        CapacityTrueUpResult result = evaluate(List.of(monthlyObs(10, 77)), List.of(pack8Policy), false);
        assertThat(result.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(result.rawExceedance()).isEqualByComparingTo("13.0000");
        assertThat(result.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(result.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(result.trueUpAmount()).isEqualByComparingTo("40000.00");
    }

    @Test
    void scenario2FromFirstExceedanceComputesExactSingleRoundArrears2416Point67() {
        // Excesses over 64: [0, 0, 1, 4, 8, 10, 13, 16, 6] => 58 core-months
        // Single-round arrears: 58 * 500 / 12 = 29000 / 12 = 2416.67 (NOT 58 * 41.67 = 2416.86!)
        TrueUpPolicyRule policy = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, ANNUAL_MAINTENANCE_RATE, Boolean.TRUE);

        CapacityTrueUpResult result = evaluate(scenario2Observations(), List.of(policy), false);
        assertThat(result.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(result.licenceAmount()).isEqualByComparingTo("40000.00");
        assertThat(result.excessCoreMonths()).isEqualByComparingTo("58.0000");
        assertThat(result.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(result.backdatingAmount()).isNotEqualByComparingTo("2416.86");
        assertThat(result.trueUpAmount()).isEqualByComparingTo("42416.67");
    }

    @Test
    void fromFirstExceedanceWithToleranceStartsAtFirstBreachWhereasFromWindowStartSumsEntireWindow() {
        // 5% tolerance -> 67.2000.
        // Month 6 (65): > 64 but <= 67.2000 (1 core above entitlement, NOT yet breached).
        // Month 7 (68): > 67.2000 (first breach -> +4), then +8 +10 +13 +16 +6 = 57 core-months.
        TrueUpPolicyRule fromFirst = policy(
                MeasurementAggregation.PEAK, "5", "1", LICENCE_RATE,
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, ANNUAL_MAINTENANCE_RATE, Boolean.TRUE);
        CapacityTrueUpResult firstResult = evaluate(scenario2Observations(), List.of(fromFirst), false);
        assertThat(firstResult.excessCoreMonths()).isEqualByComparingTo("57.0000");
        // 57 * 500 / 12 = 2375.00
        assertThat(firstResult.backdatingAmount()).isEqualByComparingTo("2375.00");
        assertThat(firstResult.trueUpAmount()).isEqualByComparingTo("42375.00");

        // FROM_WINDOW_START includes Month 6 (65 - 64 = 1) -> 58 core-months -> $2,416.67
        TrueUpPolicyRule fromStart = policy(
                MeasurementAggregation.PEAK, "5", "1", LICENCE_RATE,
                BackdatingRule.FROM_WINDOW_START, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, ANNUAL_MAINTENANCE_RATE, Boolean.TRUE);
        CapacityTrueUpResult startResult = evaluate(scenario2Observations(), List.of(fromStart), false);
        assertThat(startResult.excessCoreMonths()).isEqualByComparingTo("58.0000");
        assertThat(startResult.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(startResult.trueUpAmount()).isEqualByComparingTo("42416.67");
    }

    @Test
    void p95NearestRankAcross9And20ObservationsAndEndOfPeriodWithTieBreakers() {
        TrueUpPolicyRule p95Policy = policy(
                MeasurementAggregation.P95, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);

        // 9 observations -> ceil(0.95 * 9) = 9th sorted element -> 80.0000
        CapacityTrueUpResult p95Nine = evaluate(scenario2Observations(), List.of(p95Policy), false);
        assertThat(p95Nine.measuredUsage()).isEqualByComparingTo("80.0000");

        // 20 observations [61..80] -> ceil(0.95 * 20) = 19th sorted element -> 79.0000 (not max 80)
        List<UsageObservation> twentyObs = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Instant start = Instant.parse("2026-10-01T00:00:00Z").plusSeconds(i * 86400L);
            Instant end = start.plusSeconds(3600L);
            twentyObs.add(new UsageObservation(
                    UUID.fromString(String.format("00000000-0000-4000-8000-%012d", i)),
                    BigDecimal.valueOf(60 + i),
                    start,
                    end,
                    false));
        }
        Collections.reverse(twentyObs);
        CapacityTrueUpResult p95Twenty = evaluate(twentyObs, List.of(p95Policy), false);
        assertThat(p95Twenty.measuredUsage()).isEqualByComparingTo("79.0000");
        assertThat(p95Twenty.rawExceedance()).isEqualByComparingTo("15.0000");

        // END_OF_PERIOD on Scenario 2 picks December (70.0000)
        TrueUpPolicyRule eopPolicy = policy(
                MeasurementAggregation.END_OF_PERIOD, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);
        CapacityTrueUpResult eop = evaluate(scenario2Observations(), List.of(eopPolicy), false);
        assertThat(eop.measuredUsage()).isEqualByComparingTo("70.0000");
        assertThat(eop.rawExceedance()).isEqualByComparingTo("6.0000");
        assertThat(eop.licenceAmount()).isEqualByComparingTo("15000.00");

        // Tie-breaker: same windowEnd -> latest windowStart wins; same windowStart -> canonical UUID wins
        Instant sameEnd = Instant.parse("2026-12-31T23:59:59Z");
        UsageObservation earlierStart = new UsageObservation(
                UUID.fromString("00000000-0000-4000-8000-000000000001"),
                new BigDecimal("90"),
                Instant.parse("2026-12-01T00:00:00Z"),
                sameEnd,
                false);
        UsageObservation laterStartHighUuid = new UsageObservation(
                UUID.fromString("00000000-0000-4000-8000-000000000099"),
                new BigDecimal("75"),
                Instant.parse("2026-12-15T00:00:00Z"),
                sameEnd,
                false);
        UsageObservation laterStartLowUuid = new UsageObservation(
                UUID.fromString("00000000-0000-4000-8000-000000000010"),
                new BigDecimal("72"),
                Instant.parse("2026-12-15T00:00:00Z"),
                sameEnd,
                false);
        CapacityTrueUpResult tieResult = evaluate(
                List.of(earlierStart, laterStartHighUuid, laterStartLowUuid), List.of(eopPolicy), false);
        assertThat(tieResult.measuredUsage()).isEqualByComparingTo("72.0000");
    }

    @Test
    void overageRateModesSupportMultiplierAndListAndFailClosedWhenMisconfigured() {
        // MULTIPLIER 1.25x -> 2500 * 1.25 = 3125.0000 -> 16 * 3125 = 50,000.00
        TrueUpPolicyRule multiplierPolicy = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.MULTIPLIER, new BigDecimal("1.25"), null, null, Boolean.TRUE);
        CapacityTrueUpResult mult = evaluate(scenario2Observations(), List.of(multiplierPolicy), false);
        assertThat(mult.overageRateMode()).isEqualTo(OverageRateMode.MULTIPLIER);
        assertThat(mult.overageMultiplier()).isEqualByComparingTo("1.2500");
        assertThat(mult.overageUnitRate()).isEqualByComparingTo("3125.0000");
        assertThat(mult.licenceAmount()).isEqualByComparingTo("50000.00");
        assertThat(mult.trueUpAmount()).isEqualByComparingTo("50000.00");

        // LIST happy path (3000/core -> 16 * 3000 = 48,000.00; contracted rate ignored)
        TrueUpPolicyRule listPolicy = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.LIST, null, new BigDecimal("3000"), null, Boolean.TRUE);
        CapacityTrueUpResult list = evaluate(scenario2Observations(), List.of(listPolicy), false);
        assertThat(list.overageRateMode()).isEqualTo(OverageRateMode.LIST);
        assertThat(list.overageMultiplier()).isNull();
        assertThat(list.overageUnitRate()).isEqualByComparingTo("3000.0000");
        assertThat(list.licenceAmount()).isEqualByComparingTo("48000.00");

        // LIST missing listUnitRate -> FAIL CLOSED (zero silent fallback to contracted rate!)
        TrueUpPolicyRule missingListRate = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.LIST, null, null, null, Boolean.TRUE);
        assertThatThrownBy(() -> evaluate(scenario2Observations(), List.of(missingListRate), false))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_POLICY);
                });

        // MULTIPLIER missing or <= 0 -> FAIL CLOSED
        TrueUpPolicyRule zeroMultiplier = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.MULTIPLIER, BigDecimal.ZERO, null, null, Boolean.TRUE);
        assertThatThrownBy(() -> evaluate(scenario2Observations(), List.of(zeroMultiplier), false))
                .isInstanceOfSatisfying(UsageRatingException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo(UsageRatingException.INVALID_POLICY);
                });
    }

    @Test
    void trueDownAtRenewalRecordsCarryForwardShortfallWithoutMidTermCredit() {
        List<UsageObservation> underUsage = List.of(monthlyObs(11, 50));

        TrueUpPolicyRule atRenewal = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.AT_RENEWAL,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);
        CapacityTrueUpResult shortfall = evaluate(underUsage, List.of(atRenewal), false);
        assertThat(shortfall.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(shortfall.measuredUsage()).isEqualByComparingTo("50.0000");
        assertThat(shortfall.carryForwardShortfall()).isEqualByComparingTo("14.0000");
        assertThat(shortfall.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(shortfall.trueUpAmount()).isEqualByComparingTo("0.00");

        TrueUpPolicyRule neverTrueDown = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.NONE, TrueDownRule.NEVER,
                OverageRateMode.CONTRACTED, null, null, null, Boolean.TRUE);
        CapacityTrueUpResult noShortfall = evaluate(underUsage, List.of(neverTrueDown), false);
        assertThat(noShortfall.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(noShortfall.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(noShortfall.trueUpAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    void frozenSnapshotZeroesLicenceBackdatingAndShortfallAndPreservesOrderIndependentDigest() {
        TrueUpPolicyRule policyWithArrears = policy(
                MeasurementAggregation.PEAK, "0", "1", LICENCE_RATE,
                BackdatingRule.FROM_FIRST_EXCEEDANCE, TrueDownRule.AT_RENEWAL,
                OverageRateMode.CONTRACTED, null, null, ANNUAL_MAINTENANCE_RATE, Boolean.TRUE);

        // Frozen over-entitlement: zero licence & zero backdating
        CapacityTrueUpResult frozenOver = evaluate(scenario2Observations(), List.of(policyWithArrears), true);
        assertThat(frozenOver.outcome()).isEqualTo(TrueUpOutcome.FROZEN_SKIPPED);
        assertThat(frozenOver.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(frozenOver.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(frozenOver.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(frozenOver.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(frozenOver.trueUpAmount()).isEqualByComparingTo("0.00");

        // Frozen under-entitlement: zero carry-forward shortfall
        CapacityTrueUpResult frozenUnder = evaluate(List.of(monthlyObs(11, 50)), List.of(policyWithArrears), true);
        assertThat(frozenUnder.outcome()).isEqualTo(TrueUpOutcome.FROZEN_SKIPPED);
        assertThat(frozenUnder.carryForwardShortfall()).isEqualByComparingTo("0.0000");

        // Order-independent SHA-256 traceDigest across reversed observations & candidate policies
        List<UsageObservation> forwardObs = scenario2Observations();
        List<UsageObservation> reversedObs = new ArrayList<>(forwardObs);
        Collections.reverse(reversedObs);

        TrueUpPolicyRule lowerRung = new TrueUpPolicyRule(
                UUID.fromString("11111111-1111-4111-8111-111111111111"), 1,
                TrueUpPolicyScope.ACCOUNT, MeasurementAggregation.AVERAGE, 9,
                BigDecimal.ZERO, BigDecimal.ONE, new BigDecimal("1000"),
                BackdatingRule.NONE, TrueDownRule.NEVER);

        CapacityTrueUpResult r1 = evaluate(forwardObs, List.of(lowerRung, policyWithArrears), false);
        CapacityTrueUpResult r2 = evaluate(reversedObs, List.of(policyWithArrears, lowerRung), false);

        assertThat(r1.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(r2.backdatingAmount()).isEqualByComparingTo("2416.67");
        assertThat(r2.trueUpAmount()).isEqualByComparingTo(r1.trueUpAmount());
        assertThat(r2.traceDigest()).isEqualTo(r1.traceDigest());
        assertThat(r1.traceDigest()).matches("[0-9a-f]{64}");
    }

    @Test
    void legacyTenFieldJacksonJsonDeserializesIntoEvaluateTrueUpRequestWithSafeDefaults() throws Exception {
        String legacyJson = """
                {
                  "subscriptionId": "SUB-SCENARIO-2",
                  "contractId": "CTR-SCENARIO-2",
                  "metricCode": "CORE",
                  "currencyCode": "USD",
                  "contractedEntitlement": 64,
                  "assessmentDate": "2026-12-31",
                  "snapshotFrozen": false,
                  "candidatePolicies": [
                    {
                      "policyId": "22222222-2222-4222-8222-222222222222",
                      "policyVersion": 1,
                      "scope": "AGREEMENT",
                      "aggregation": "AVERAGE",
                      "measurementWindowMonths": 9,
                      "tolerancePct": 0,
                      "packSize": 1,
                      "overageUnitRate": 2500,
                      "backdatingRule": "NONE",
                      "trueDownRule": "NEVER"
                    }
                  ]
                }
                """;

        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        EvaluateTrueUpRequest request = mapper.readValue(legacyJson, EvaluateTrueUpRequest.class);

        assertThat(request.candidatePolicies()).hasSize(1);
        TrueUpPolicyRule deserialized = request.candidatePolicies().getFirst();
        assertThat(deserialized.overageRateMode()).isEqualTo(OverageRateMode.CONTRACTED);
        assertThat(deserialized.wholeUnitRounding()).isTrue();
        assertThat(deserialized.overageMultiplier()).isNull();
        assertThat(deserialized.listUnitRate()).isNull();
        assertThat(deserialized.annualMaintenanceRate()).isNull();

        // Confirm deserialized legacy policy evaluates Scenario 2 AVERAGE with OQ8-A whole-unit rounding
        CapacityTrueUpResult result = evaluate(scenario2Observations(), request.candidatePolicies(), false);
        assertThat(result.measuredUsage()).isEqualByComparingTo("70.0000");
        assertThat(result.trueUpAmount()).isEqualByComparingTo("15000.00");
    }

    private static CapacityTrueUpResult evaluate(
            List<UsageObservation> observations,
            List<TrueUpPolicyRule> policies,
            boolean frozen) {
        return CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT,
                "SUB-SCENARIO-2",
                "CTR-SCENARIO-2",
                "CORE",
                "USD",
                ENTITLEMENT,
                ASSESSMENT_DATE,
                observations,
                policies,
                frozen));
    }

    private static List<UsageObservation> scenario2Observations() {
        List<UsageObservation> observations = new ArrayList<>(SCENARIO_2_PEAKS.length);
        // Months 4..12 of 2026 fall cleanly inside the 9-month rolling window ending 2026-12-31
        for (int i = 0; i < SCENARIO_2_PEAKS.length; i++) {
            observations.add(monthlyObs(4 + i, SCENARIO_2_PEAKS[i]));
        }
        return observations;
    }

    private static UsageObservation monthlyObs(int month2026, int peakCores) {
        LocalDate start = LocalDate.of(2026, month2026, 1);
        Instant startInstant = start.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endInstant = start.plusMonths(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusSeconds(1);
        return new UsageObservation(
                UUID.fromString(String.format("00000000-0000-4000-8000-0000000002%02d", month2026)),
                BigDecimal.valueOf(peakCores),
                startInstant,
                endInstant,
                false);
    }

    private static TrueUpPolicyRule policy(
            MeasurementAggregation aggregation,
            String tolerancePct,
            String packSize,
            BigDecimal overageRate,
            BackdatingRule backdatingRule,
            TrueDownRule trueDownRule,
            OverageRateMode rateMode,
            BigDecimal multiplier,
            BigDecimal listRate,
            BigDecimal annualMaintenanceRate,
            Boolean wholeUnitRounding) {
        return new TrueUpPolicyRule(
                UUID.fromString("33333333-3333-4333-8333-333333333333"),
                1,
                TrueUpPolicyScope.CLAUSE,
                aggregation,
                9,
                new BigDecimal(tolerancePct),
                new BigDecimal(packSize),
                overageRate,
                backdatingRule,
                trueDownRule,
                rateMode,
                multiplier,
                listRate,
                annualMaintenanceRate,
                wholeUnitRounding);
    }
}
