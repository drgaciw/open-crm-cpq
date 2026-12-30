package com.opencrm.contract.usage.rating;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.contract.usage.ingestion.UsageRecord;
import com.opencrm.contract.usage.ingestion.UsageRecordRepository;
import com.opencrm.contract.usage.persistence.CapacityTrueUpAssessmentRepository;
import com.opencrm.contract.usage.persistence.CapacityTrueUpPreviewDto;
import com.opencrm.contract.usage.persistence.EvaluateTrueUpRequest;
import com.opencrm.contract.usage.persistence.OutboxUsageRatedEventPublisher;
import com.opencrm.contract.usage.persistence.RatedUsagePeriodRepository;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidence.PinnedReading;
import com.opencrm.contract.usage.persistence.TrueUpSnapshotEvidenceLoader;
import com.opencrm.contract.usage.persistence.UsageRatingPersistenceService;
import com.opencrm.contract.usage.provenance.MeterReadingStatus;
import com.opencrm.contract.usage.provenance.TrueUpSnapshotStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DRG-1034 ([Pricing F6]) Capacity True-Up AC-TU-1..6 acceptance regression tests against shipped behavior.
 *
 * <p>Preserves all NEEDS_OWNER (drg only) behaviors untouched — notably TU-1 cliff semantics over
 * contracted entitlement (not excess-only above tolerance), default {@link TrueDownRule#NEVER},
 * backdating rules, OQ8-A whole-unit rounding on {@code AVERAGE}, and whole-rule 5-rung precedence.
 */
@Tag("unit")
@DisplayName("DRG-1034 ([Pricing F6]): Capacity True-Up AC-TU-1..6 acceptance regression tests")
class CapacityTrueUpAcceptanceCriteriaTest {

    private static final UUID TENANT = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final LocalDate ASSESSMENT_DATE = LocalDate.of(2026, 12, 31);
    private static final BigDecimal ENTITLEMENT_100 = new BigDecimal("100");
    private static final BigDecimal RATE_40 = new BigDecimal("40.00");

    @Test
    @DisplayName("AC-TU-1: entitlement=100, tolerance=5%, PEAK=104 and exact boundary PEAK=105 both yield WITHIN_TOLERANCE and 0.00 charge")
    void acTu1WithinToleranceAndExactBoundaryYieldZeroCharge() {
        TrueUpPolicyRule rule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);

        CapacityTrueUpResult peak104 = evaluate(List.of(monthlyObs(10, "104")), List.of(rule), false);
        assertThat(peak104.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(peak104.toleranceThreshold()).isEqualByComparingTo("105.0000");
        assertThat(peak104.measuredUsage()).isEqualByComparingTo("104.0000");
        assertThat(peak104.rawExceedance()).isEqualByComparingTo("4.0000");
        assertThat(peak104.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(peak104.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(peak104.trueUpAmount()).isEqualByComparingTo("0.00");

        CapacityTrueUpResult peak105 = evaluate(List.of(monthlyObs(11, "105")), List.of(rule), false);
        assertThat(peak105.outcome()).isEqualTo(TrueUpOutcome.WITHIN_TOLERANCE);
        assertThat(peak105.toleranceThreshold()).isEqualByComparingTo("105.0000");
        assertThat(peak105.measuredUsage()).isEqualByComparingTo("105.0000");
        assertThat(peak105.rawExceedance()).isEqualByComparingTo("5.0000");
        assertThat(peak105.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(peak105.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(peak105.trueUpAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("AC-TU-2: entitlement=100, tolerance=5%, PEAK=113, pack=8, rate=40.00 -> cliff exceedance=13, rounded=16, charge=640.00 + all 5 aggregation modes")
    void acTu2CliffExceedancePackRoundingAndAllFiveAggregationModes() {
        // TU-1 shipped cliff semantics over entitlement=100 (NOT excess-only 113 - 105 = 8)
        TrueUpPolicyRule peakRule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);

        CapacityTrueUpResult peak = evaluate(List.of(monthlyObs(10, "102"), monthlyObs(11, "113")), List.of(peakRule), false);
        assertThat(peak.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(peak.measuredUsage()).isEqualByComparingTo("113.0000");
        assertThat(peak.rawExceedance()).isEqualByComparingTo("13.0000");
        assertThat(peak.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(peak.licenceAmount()).isEqualByComparingTo("640.00");
        assertThat(peak.trueUpAmount()).isEqualByComparingTo("640.00");

        // AVERAGE with default OQ8-A wholeUnitRounding=true: (100 + 110 + 113) / 3 = 107.6667 -> 108.0000 -> exceedance 8 -> pack 8 -> 320.00
        TrueUpPolicyRule avgRule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.AVERAGE,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        List<UsageObservation> threeMonths = List.of(monthlyObs(9, "100"), monthlyObs(10, "110"), monthlyObs(11, "113"));
        CapacityTrueUpResult avg = evaluate(threeMonths, List.of(avgRule), false);
        assertThat(avg.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(avg.measuredUsage()).isEqualByComparingTo("108.0000");
        assertThat(avg.rawExceedance()).isEqualByComparingTo("8.0000");
        assertThat(avg.roundedOverageUnits()).isEqualByComparingTo("8.0000");
        assertThat(avg.trueUpAmount()).isEqualByComparingTo("320.00");

        // SUM: 40 + 40 + 33 = 113 -> exceedance 13 -> rounded 16 -> 640.00
        TrueUpPolicyRule sumRule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.SUM,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        CapacityTrueUpResult sum = evaluate(
                List.of(monthlyObs(9, "40"), monthlyObs(10, "40"), monthlyObs(11, "33")),
                List.of(sumRule), false);
        assertThat(sum.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(sum.measuredUsage()).isEqualByComparingTo("113.0000");
        assertThat(sum.rawExceedance()).isEqualByComparingTo("13.0000");
        assertThat(sum.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(sum.trueUpAmount()).isEqualByComparingTo("640.00");

        // P95 (nearest-rank over 20 observations [96..115] -> 19th sorted = 114 -> exceedance 14 -> rounded 16 -> 640.00)
        List<UsageObservation> twentyObs = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            Instant start = Instant.parse("2026-10-01T00:00:00Z").plusSeconds(i * 86_400L);
            twentyObs.add(new UsageObservation(
                    UUID.fromString(String.format("00000000-0000-4000-8000-%012d", i + 1)),
                    BigDecimal.valueOf(96 + i), start, start.plusSeconds(3_600L), false));
        }
        TrueUpPolicyRule p95Rule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.P95,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        CapacityTrueUpResult p95 = evaluate(twentyObs, List.of(p95Rule), false);
        assertThat(p95.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(p95.measuredUsage()).isEqualByComparingTo("114.0000");
        assertThat(p95.rawExceedance()).isEqualByComparingTo("14.0000");
        assertThat(p95.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(p95.trueUpAmount()).isEqualByComparingTo("640.00");

        // END_OF_PERIOD: picks latest windowEnd (Dec = 113) even when earlier month was higher (Nov = 130)
        TrueUpPolicyRule eopRule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.END_OF_PERIOD,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        CapacityTrueUpResult eop = evaluate(
                List.of(monthlyObs(11, "130"), monthlyObs(12, "113")),
                List.of(eopRule), false);
        assertThat(eop.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(eop.measuredUsage()).isEqualByComparingTo("113.0000");
        assertThat(eop.rawExceedance()).isEqualByComparingTo("13.0000");
        assertThat(eop.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(eop.trueUpAmount()).isEqualByComparingTo("640.00");
    }

    @Test
    @DisplayName("AC-TU-3: usage=96 below entitlement=100 -> AT_RENEWAL surfaces carryForwardShortfall=4.0000 with 0.00 credit; NEVER keeps 0.0000")
    void acTu3TrueDownAtRenewalVsNeverDefault() {
        List<UsageObservation> usage96 = List.of(monthlyObs(11, "96"));

        TrueUpPolicyRule atRenewal = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.AT_RENEWAL, null, Boolean.TRUE);
        CapacityTrueUpResult renewalResult = evaluate(usage96, List.of(atRenewal), false);
        assertThat(renewalResult.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(renewalResult.carryForwardShortfall()).isEqualByComparingTo("4.0000");
        assertThat(renewalResult.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(renewalResult.trueUpAmount()).isEqualByComparingTo("0.00");

        TrueUpPolicyRule never = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        CapacityTrueUpResult neverResult = evaluate(usage96, List.of(never), false);
        assertThat(neverResult.outcome()).isEqualTo(TrueUpOutcome.NO_EXCEEDANCE);
        assertThat(neverResult.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(neverResult.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(neverResult.trueUpAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("AC-TU-4: frozen snapshot returns FROZEN_SKIPPED and 0.00 charge (zero licence, backdating, and shortfall)")
    void acTu4FrozenSnapshotYieldsFrozenSkippedAndZeroCharge() {
        TrueUpPolicyRule rule = rule(
                TrueUpPolicyScope.CLAUSE, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.FROM_WINDOW_START, TrueDownRule.AT_RENEWAL,
                new BigDecimal("100.00"), Boolean.TRUE);

        CapacityTrueUpResult frozen = evaluate(List.of(monthlyObs(10, "113")), List.of(rule), true);
        assertThat(frozen.outcome()).isEqualTo(TrueUpOutcome.FROZEN_SKIPPED);
        assertThat(frozen.rawExceedance()).isEqualByComparingTo("0.0000");
        assertThat(frozen.roundedOverageUnits()).isEqualByComparingTo("0.0000");
        assertThat(frozen.licenceAmount()).isEqualByComparingTo("0.00");
        assertThat(frozen.excessCoreMonths()).isEqualByComparingTo("0.0000");
        assertThat(frozen.backdatingAmount()).isEqualByComparingTo("0.00");
        assertThat(frozen.carryForwardShortfall()).isEqualByComparingTo("0.0000");
        assertThat(frozen.trueUpAmount()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("AC-TU-5: FROM_WINDOW_START backdating computes single-round arrears = excessCoreMonths * annualMaintenanceRate / 12 (scale 2)")
    void acTu5BackdatingFromWindowStartSingleRoundingArrears() {
        // Months 9..11 usages: 103 (+3), 107 (+7), 113 (+13) -> 23 excess core-months over entitlement 100.
        // annualMaintenanceRate = 500.00 -> single-round arrears = 23 * 500 / 12 = 11500 / 12 = 958.33
        // (vs pre-rounded monthly rate 41.67 * 23 = 958.41).
        TrueUpPolicyRule rule = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.FROM_WINDOW_START, TrueDownRule.NEVER,
                new BigDecimal("500.00"), Boolean.TRUE);

        List<UsageObservation> observations = List.of(
                monthlyObs(9, "103"),
                monthlyObs(10, "107"),
                monthlyObs(11, "113"));

        CapacityTrueUpResult result = evaluate(observations, List.of(rule), false);
        assertThat(result.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(result.licenceAmount()).isEqualByComparingTo("640.00");
        assertThat(result.excessCoreMonths()).isEqualByComparingTo("23.0000");
        assertThat(result.backdatingAmount()).isEqualByComparingTo("958.33");
        assertThat(result.backdatingAmount()).isNotEqualByComparingTo("958.41");
        assertThat(result.trueUpAmount()).isEqualByComparingTo("1598.33");
    }

    @Test
    @DisplayName("AC-TU-6: strict 5-rung precedence CLAUSE > LINE > AGREEMENT > ACCOUNT > DEFAULT (whole-rule winner) + read-only dry-run preview performs zero writes")
    void acTu6FiveRungPrecedenceAndReadOnlyDryRunPreview() {
        TrueUpPolicyRule defaultRung = rule(TrueUpPolicyScope.DEFAULT, 5, MeasurementAggregation.PEAK,
                "0", "1", new BigDecimal("10.00"), BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        TrueUpPolicyRule accountRung = rule(TrueUpPolicyScope.ACCOUNT, 4, MeasurementAggregation.PEAK,
                "0", "1", new BigDecimal("20.00"), BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        TrueUpPolicyRule agreementRung = rule(TrueUpPolicyScope.AGREEMENT, 3, MeasurementAggregation.PEAK,
                "0", "1", new BigDecimal("30.00"), BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        TrueUpPolicyRule lineRung = rule(TrueUpPolicyScope.LINE, 2, MeasurementAggregation.PEAK,
                "0", "1", new BigDecimal("40.00"), BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        TrueUpPolicyRule clauseRung = rule(TrueUpPolicyScope.CLAUSE, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);

        // Verify strict full 5-rung ordering regardless of input list order
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRung, accountRung, agreementRung, lineRung, clauseRung)).scope())
                .isEqualTo(TrueUpPolicyScope.CLAUSE);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRung, accountRung, agreementRung, lineRung)).scope())
                .isEqualTo(TrueUpPolicyScope.LINE);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRung, accountRung, agreementRung)).scope())
                .isEqualTo(TrueUpPolicyScope.AGREEMENT);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(
                List.of(defaultRung, accountRung)).scope())
                .isEqualTo(TrueUpPolicyScope.ACCOUNT);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(List.of(defaultRung)).scope())
                .isEqualTo(TrueUpPolicyScope.DEFAULT);
        assertThat(CapacityTrueUpPolicyCalculator.resolveWinningPolicy(List.of()).scope())
                .isEqualTo(TrueUpPolicyScope.DEFAULT);

        // Dry-run preview via UsageRatingPersistenceService.previewTrueUp: zero assessment & zero audit writes
        UsageRecordRepository usageRepo = mock(UsageRecordRepository.class);
        RatedUsagePeriodRepository ratedRepo = mock(RatedUsagePeriodRepository.class);
        CapacityTrueUpAssessmentRepository trueUpRepo = mock(CapacityTrueUpAssessmentRepository.class);
        AuditTrailService auditTrail = mock(AuditTrailService.class);
        OutboxUsageRatedEventPublisher outbox = mock(OutboxUsageRatedEventPublisher.class);

        UsageRecord record = UsageRecord.builder()
                .id(UUID.fromString("00000000-0000-4000-8000-000000000999"))
                .tenantId(TENANT)
                .subscriptionId("SUB-TU-6")
                .metricCode("CORE")
                .quantity(new BigDecimal("113"))
                .windowStart(Instant.parse("2026-11-01T00:00:00Z"))
                .windowEnd(Instant.parse("2026-11-30T23:59:59Z"))
                .lateArrival(false)
                .build();
        UUID snapshotId = UUID.randomUUID();
        TrueUpSnapshotEvidenceLoader snapshotLoader = mock(TrueUpSnapshotEvidenceLoader.class);
        when(snapshotLoader.requireEligible(TENANT, snapshotId, "SUB-TU-6", "CORE", "CTR-TU-6"))
                .thenReturn(new TrueUpSnapshotEvidence(
                        snapshotId, TENANT, UUID.fromString("11111111-1111-4111-8111-111111111111"),
                        "SUB-TU-6", "CORE", record.getWindowStart(), record.getWindowEnd(),
                        TrueUpSnapshotStatus.FROZEN, "f".repeat(64), false,
                        List.of(new PinnedReading(
                                record.getId(), record.getQuantity(), MeterReadingStatus.ATTESTED, "a".repeat(64),
                                record.getWindowStart(), record.getWindowEnd(), false, null,
                                MeterReadingStatus.ATTESTED))));

        UsageRatingPersistenceService service = new UsageRatingPersistenceService(
                usageRepo, ratedRepo, trueUpRepo, outbox, auditTrail, snapshotLoader,
                java.time.Clock.systemUTC());

        CapacityTrueUpPreviewDto preview = service.previewTrueUp(TENANT, new EvaluateTrueUpRequest(
                "SUB-TU-6", "CTR-TU-6", "CORE", "USD", ENTITLEMENT_100, ASSESSMENT_DATE,
                List.of(defaultRung, clauseRung), false, snapshotId));
        assertThat(preview.snapshotId()).isEqualTo(snapshotId);
        assertThat(preview.snapshotContentHash()).isEqualTo("f".repeat(64));

        assertThat(preview.winningScope()).isEqualTo(TrueUpPolicyScope.CLAUSE);
        assertThat(preview.outcome()).isEqualTo(TrueUpOutcome.TRUE_UP_REQUIRED);
        assertThat(preview.rawExceedance()).isEqualByComparingTo("13.0000");
        assertThat(preview.roundedOverageUnits()).isEqualByComparingTo("16.0000");
        assertThat(preview.trueUpAmount()).isEqualByComparingTo("640.00");
        verifyNoInteractions(trueUpRepo, auditTrail, ratedRepo, outbox);
    }

    @Test
    void newTermsChargeOnlyAboveToleranceAndKeepTheLegacyTraceDistinct() {
        TrueUpPolicyRule policy = rule(
                TrueUpPolicyScope.AGREEMENT, 1, MeasurementAggregation.PEAK,
                "5", "8", RATE_40, BackdatingRule.NONE, TrueDownRule.NEVER, null, Boolean.TRUE);
        for (String peak : List.of("105", "113")) {
            CapacityTrueUpInput input = new CapacityTrueUpInput(
                    TENANT, "SUB-TU-AC", "CTR-TU-AC", "CORE", "USD", ENTITLEMENT_100,
                    ASSESSMENT_DATE, List.of(monthlyObs(11, peak)), List.of(policy), false);
            CapacityTrueUpResult result = CapacityTrueUpPolicyCalculator.evaluateNewTerms(input);
            CapacityTrueUpResult legacy = CapacityTrueUpPolicyCalculator.evaluate(input);
            assertThat(result.toleranceThreshold()).isEqualByComparingTo("105");
            assertThat(result.traceDigest()).isNotEqualTo(legacy.traceDigest());
            assertThat(result.traceDigest()).isEqualTo(CapacityTrueUpPolicyCalculator.evaluateNewTerms(input).traceDigest());
            if (peak.equals("105")) {
                assertThat(result.rawExceedance()).isZero();
                assertThat(result.trueUpAmount()).isZero();
            } else {
                assertThat(result.rawExceedance()).isEqualByComparingTo("8");
                assertThat(result.roundedOverageUnits()).isEqualByComparingTo("8");
                assertThat(result.trueUpAmount()).isEqualByComparingTo("320");
                assertThat(legacy.trueUpAmount()).isEqualByComparingTo("640");
            }
        }
    }

    private static CapacityTrueUpResult evaluate(
            List<UsageObservation> observations,
            List<TrueUpPolicyRule> policies,
            boolean frozen) {
        return CapacityTrueUpPolicyCalculator.evaluate(new CapacityTrueUpInput(
                TENANT, "SUB-TU-AC", "CTR-TU-AC", "CORE", "USD",
                ENTITLEMENT_100, ASSESSMENT_DATE, observations, policies, frozen));
    }

    private static UsageObservation monthlyObs(int month2026, String quantity) {
        LocalDate start = LocalDate.of(2026, month2026, 1);
        Instant startInstant = start.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant endInstant = start.plusMonths(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusSeconds(1);
        return new UsageObservation(
                UUID.fromString(String.format("00000000-0000-4000-8000-0000000003%02d", month2026)),
                new BigDecimal(quantity), startInstant, endInstant, false);
    }

    private static TrueUpPolicyRule rule(
            TrueUpPolicyScope scope,
            int version,
            MeasurementAggregation aggregation,
            String tolerancePct,
            String packSize,
            BigDecimal overageRate,
            BackdatingRule backdatingRule,
            TrueDownRule trueDownRule,
            BigDecimal annualMaintenanceRate,
            Boolean wholeUnitRounding) {
        return new TrueUpPolicyRule(
                UUID.nameUUIDFromBytes((scope.name() + "-" + version).getBytes()),
                version, scope, aggregation, 9,
                new BigDecimal(tolerancePct), new BigDecimal(packSize), overageRate,
                backdatingRule, trueDownRule, OverageRateMode.CONTRACTED,
                null, null, annualMaintenanceRate, wholeUnitRounding);
    }
}
