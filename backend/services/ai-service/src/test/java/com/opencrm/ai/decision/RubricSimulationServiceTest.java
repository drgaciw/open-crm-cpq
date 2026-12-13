package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.HardRule;
import com.opencrm.ai.decision.DecisionModels.MandatoryControlResult;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.QuestionKind;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricLevel;
import com.opencrm.ai.decision.DecisionModels.RubricQuestion;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.ai.decision.RubricSimulationModels.CaseCategory;
import com.opencrm.ai.decision.RubricSimulationModels.CaseSimulationDiff;
import com.opencrm.ai.decision.RubricSimulationModels.CriterionContributionDiff;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckInput;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckKind;
import com.opencrm.ai.decision.RubricSimulationModels.ProviderFixtureCheckResult;
import com.opencrm.ai.decision.RubricSimulationModels.RankReversalExplanation;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedCaseFixture;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedFact;
import com.opencrm.ai.decision.RubricSimulationModels.RecordedScoreFixture;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationReport;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationRequest;
import com.opencrm.ai.decision.RubricSimulationModels.ScoreReplayBreakdown;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1072 (Decision N4: N4.1, N4.2, N4.3) offline rubric simulation and recorded-case replay unit tests.
 */
@Tag("unit")
@DisplayName("DRG-1072 (N4.1..N4.3) offline rubric simulation & recorded replay")
class RubricSimulationServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T12:00:00Z");
    private static final String TENANT = "11111111-1111-4111-8111-111111111111";

    private static final List<RubricLevel> THREE_LEVELS = List.of(
            new RubricLevel("0", "Low"),
            new RubricLevel("1", "Medium"),
            new RubricLevel("2", "High"));

    private RubricSimulationService newService(DecisionGovernanceRepository repo) {
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionGovernanceRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(repo);
        return new RubricSimulationService(
                new DecisionScoringEngine(),
                new DecisionRubricValidator(),
                provider,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    private RubricVersionRecord packageRecord(
            String key,
            int version,
            RubricStatus status,
            List<RubricQuestion> questions,
            List<HardRule> hardRules) {
        RubricDefinition def = new RubricDefinition(
                key,
                "Deal priority simulation rubric v" + version,
                questions,
                hardRules,
                Set.of("account_arr", "close_window_days"));
        CapabilityProfile profile = new CapabilityProfile(
                Set.of(ProviderKind.JEV, ProviderKind.GEMINI),
                Map.of(ProviderKind.JEV, "jev-v2", ProviderKind.GEMINI, "gemini-2.5-pro"),
                10,
                4096,
                Map.of(ProviderKind.JEV, "rel-jev-2026-12", ProviderKind.GEMINI, "rel-gem-2026-12"));
        return new RubricVersionRecord(
                UUID.randomUUID(),
                TENANT,
                key,
                version,
                status,
                "author-1",
                "approver-1",
                "digest-v" + version,
                def,
                profile,
                null,
                FIXED_NOW.minusSeconds(3600),
                FIXED_NOW.minusSeconds(1800),
                status == RubricStatus.ACTIVE ? FIXED_NOW.minusSeconds(900) : null,
                null);
    }

    @Test
    @DisplayName("N4.1: weight change reverses ranking of two cases, explained by per-criterion contribution diff, without mutating live state")
    void n4_1_weightChangeReversesRankingExplainedByContributionDiff() {
        DecisionGovernanceRepository repo = mock(DecisionGovernanceRepository.class);
        RubricSimulationService service = newService(repo);

        HardRule mandatoryApprovalRule = new HardRule("mandatory-cfo-approval", "discount_pct <= 25", "Finance");

        RubricVersionRecord active = packageRecord(
                "deal-priority", 1, RubricStatus.ACTIVE,
                List.of(
                        new RubricQuestion("fit", QuestionKind.SCORE, "Strategic fit",
                                new BigDecimal("0.70"), true, THREE_LEVELS, List.of(), List.of("account_arr")),
                        new RubricQuestion("urgency", QuestionKind.SCORE, "Close urgency",
                                new BigDecimal("0.30"), true, THREE_LEVELS, List.of(), List.of("close_window_days"))),
                List.of(mandatoryApprovalRule));

        RubricVersionRecord candidate = packageRecord(
                "deal-priority", 2, RubricStatus.TESTED,
                List.of(
                        new RubricQuestion("fit", QuestionKind.SCORE, "Strategic fit",
                                new BigDecimal("0.30"), true, THREE_LEVELS, List.of(), List.of("account_arr")),
                        new RubricQuestion("urgency", QuestionKind.SCORE, "Close urgency",
                                new BigDecimal("0.70"), true, THREE_LEVELS, List.of(), List.of("close_window_days"))),
                List.of(mandatoryApprovalRule));

        // Case A: fit=100, urgency=0 -> active 70.0000, candidate 30.0000
        RecordedCaseFixture caseA = new RecordedCaseFixture(
                "case-A", "OPPORTUNITY", "opp-A", CaseCategory.STANDARD,
                FIXED_NOW.minusSeconds(600),
                List.of(new RecordedFact("f1", "account_arr", "250000", FIXED_NOW.minusSeconds(700), false)),
                ProviderKind.JEV, true, null,
                List.of(
                        new RecordedScoreFixture("fit", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                                null, List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                null, "jev-v2", "resp-a1", new BigDecimal("0.010000"), 120L),
                        new RecordedScoreFixture("urgency", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                                null, List.of(BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO),
                                null, "jev-v2", "resp-a2", new BigDecimal("0.010000"), 110L)),
                List.of(), List.of(), List.of(),
                false, null, false, new BigDecimal("0.020000"), 230L);

        // Case B: fit=25, urgency=100 -> active 47.5000, candidate 77.5000 (reverses ahead of Case A!)
        RecordedCaseFixture caseB = new RecordedCaseFixture(
                "case-B", "OPPORTUNITY", "opp-B", CaseCategory.BOUNDARY,
                FIXED_NOW.minusSeconds(600),
                List.of(new RecordedFact("f2", "close_window_days", "5", FIXED_NOW.minusSeconds(700), false)),
                ProviderKind.JEV, true, null,
                List.of(
                        new RecordedScoreFixture("fit", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                                null, List.of(new BigDecimal("0.50"), new BigDecimal("0.50"), BigDecimal.ZERO),
                                null, "jev-v2", "resp-b1", new BigDecimal("0.010000"), 130L),
                        new RecordedScoreFixture("urgency", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                                null, List.of(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE),
                                null, "jev-v2", "resp-b2", new BigDecimal("0.010000"), 140L)),
                List.of(), List.of(), List.of(),
                false, null, false, new BigDecimal("0.020000"), 270L);

        RubricSimulationReport report = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("deal-priority", active, candidate, List.of(caseA, caseB), List.of()));

        assertThat(report.executionMode()).isEqualTo(RubricSimulationModels.EXECUTION_MODE_OFFLINE_REPLAY);
        assertThat(report.externalNetworkCallsMade()).isFalse();
        assertThat(report.liveStateMutated()).isFalse();
        assertThat(report.promotionBlocked()).isFalse();
        assertThat(report.comparedCases()).isEqualTo(2);
        assertThat(report.changedRecommendationCount()).isEqualTo(2);
        assertThat(report.rankReversals()).hasSize(1);

        RankReversalExplanation rev = report.rankReversals().get(0);
        assertThat(rev.higherCaseIdBefore()).isEqualTo("case-A");
        assertThat(rev.lowerCaseIdBefore()).isEqualTo("case-B");
        assertThat(rev.higherScoreBefore()).isEqualByComparingTo("70.0000");
        assertThat(rev.lowerScoreBefore()).isEqualByComparingTo("47.5000");
        assertThat(rev.higherScoreAfter()).isEqualByComparingTo("30.0000");
        assertThat(rev.lowerScoreAfter()).isEqualByComparingTo("77.5000");

        // Promoted case (case-B) contribution diffs explain exact gain on urgency (+40) vs loss on fit (-10)
        Map<String, CriterionContributionDiff> promotedDiffs = rev.promotedCaseContributionDiffs().stream()
                .collect(java.util.stream.Collectors.toMap(CriterionContributionDiff::questionId, d -> d));
        assertThat(promotedDiffs.get("fit").currentContribution()).isEqualByComparingTo("17.5000");
        assertThat(promotedDiffs.get("fit").candidateContribution()).isEqualByComparingTo("7.5000");
        assertThat(promotedDiffs.get("fit").deltaContribution()).isEqualByComparingTo("-10.0000");
        assertThat(promotedDiffs.get("urgency").currentContribution()).isEqualByComparingTo("30.0000");
        assertThat(promotedDiffs.get("urgency").candidateContribution()).isEqualByComparingTo("70.0000");
        assertThat(promotedDiffs.get("urgency").deltaContribution()).isEqualByComparingTo("40.0000");

        // Active release object was never mutated
        assertThat(active.status()).isEqualTo(RubricStatus.ACTIVE);
        assertThat(active.definition().questions().get(0).weight()).isEqualByComparingTo("0.70");

        verify(repo).appendSimulationReport(any(RubricSimulationReport.class), eq("alice"));
    }

    @Test
    @DisplayName("N4.1: candidate altering mandatory approval is blocked from promotion with explicit authority-violation finding")
    void n4_1_candidateAlteringMandatoryApprovalBlockedFromPromotion() {
        RubricSimulationService service = newService(null);

        RubricQuestion q = new RubricQuestion("fit", QuestionKind.SCORE, "Strategic fit",
                BigDecimal.ONE, true, THREE_LEVELS, List.of(), List.of("account_arr"));

        RubricVersionRecord active = packageRecord(
                "discount-approval", 1, RubricStatus.ACTIVE,
                List.of(q),
                List.of(new HardRule("mandatory-cfo-approval", "discount_pct > 20 -> CFO_REQUIRED", "Finance")));

        // Candidate relaxes/removes the mandatory CFO approval hard rule AND attempts to override mandatory approval on a case
        RubricVersionRecord relaxingCandidate = packageRecord(
                "discount-approval", 2, RubricStatus.TESTED,
                List.of(q),
                List.of(new HardRule("mandatory-cfo-approval", "discount_pct > 40 -> CFO_REQUIRED", "Finance")));

        RecordedCaseFixture blockedCase = new RecordedCaseFixture(
                "case-approval-1", "QUOTE", "q-101", CaseCategory.RARE_HIGH_IMPACT,
                FIXED_NOW.minusSeconds(300),
                List.of(),
                ProviderKind.JEV, true, null,
                List.of(new RecordedScoreFixture("fit", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                        null, List.of(BigDecimal.ZERO, new BigDecimal("0.20"), new BigDecimal("0.80")),
                        null, "jev-v2", "resp-1", new BigDecimal("0.01"), 95L)),
                List.of(), List.of(),
                List.of(new MandatoryControlResult("cfo-approval-gate", false, "Finance", "Discount exceeds 20%")),
                true, "CFO", true, new BigDecimal("0.01"), 95L);

        RubricSimulationReport report = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("discount-approval", active, relaxingCandidate, List.of(blockedCase), List.of()));

        assertThat(report.promotionBlocked()).isTrue();
        assertThat(report.liveStateMutated()).isFalse();
        assertThat(report.authorityViolations()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(report.authorityViolations())
                .extracting(v -> v.code())
                .contains(RubricSimulationService.MANDATORY_APPROVAL_ALTERED);
        assertThat(report.caseDiffs().get(0).authorityViolation()).isTrue();
    }

    @Test
    @DisplayName("N4.2: excludes facts known after decisionDate and reports incomplete replay separately from live re-evaluation")
    void n4_2_pointInTimeLeakageExcludedAndIncompleteReplaySeparatedFromLiveReeval() {
        RubricSimulationService service = newService(null);

        RubricQuestion q = new RubricQuestion("fit", QuestionKind.SCORE, "Strategic fit",
                BigDecimal.ONE, true, THREE_LEVELS, List.of(), List.of("account_arr"));
        RubricVersionRecord active = packageRecord("deal-priority", 1, RubricStatus.ACTIVE, List.of(q), List.of());
        RubricVersionRecord candidate = packageRecord("deal-priority", 2, RubricStatus.TESTED, List.of(q), List.of());

        Instant decisionDate = Instant.parse("2026-11-15T10:00:00Z");

        RecordedCaseFixture pitCase = new RecordedCaseFixture(
                "case-pit", "OPPORTUNITY", "opp-pit", CaseCategory.REDACTION,
                decisionDate,
                List.of(
                        new RecordedFact("fact-known-before", "account_arr", "120000",
                                decisionDate.minusSeconds(86_400), false),
                        new RecordedFact("fact-leaked-after", "account_arr", "500000-closed-won",
                                decisionDate.plusSeconds(86_400), false)),
                ProviderKind.JEV, true, null,
                List.of(new RecordedScoreFixture("fit", List.of("0", "1", "2"), List.of("Low", "Medium", "High"),
                        null, List.of(BigDecimal.ZERO, new BigDecimal("0.30"), new BigDecimal("0.70")),
                        null, "jev-v2", "resp-pit", new BigDecimal("0.01"), 80L)),
                List.of(), List.of(), List.of(),
                false, null, false, new BigDecimal("0.01"), 80L);

        RecordedCaseFixture unavailableCase = new RecordedCaseFixture(
                "case-unavailable", "OPPORTUNITY", "opp-unavail", CaseCategory.PROVIDER_FAILURE,
                decisionDate,
                List.of(new RecordedFact("fact-ok", "account_arr", "80000", decisionDate.minusSeconds(3600), true)),
                ProviderKind.JEV, false, "MODEL_ANSWER_UNAVAILABLE",
                List.of(), List.of(), List.of(), List.of(),
                false, null, false, BigDecimal.ZERO, 0L);

        RubricSimulationReport report = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("deal-priority", active, candidate, List.of(pitCase, unavailableCase), List.of()));

        assertThat(report.totalCases()).isEqualTo(2);
        assertThat(report.comparedCases()).isEqualTo(1);
        assertThat(report.excludedFactCount()).isEqualTo(1);
        assertThat(report.excludedFactsByReason()).containsEntry(RubricSimulationService.POINT_IN_TIME_LEAKAGE, 1);

        CaseSimulationDiff pitDiff = report.caseDiffs().get(0);
        assertThat(pitDiff.includedFactIds()).containsExactly("fact-known-before");
        assertThat(pitDiff.excludedFactIds()).containsExactly("fact-leaked-after");

        // Incomplete replay strictly separate from live re-evaluation (0)
        assertThat(report.incompleteReplayCount()).isEqualTo(1);
        assertThat(report.liveReevaluationCount()).isZero();
        assertThat(report.excludedCaseCount()).isEqualTo(1);
        assertThat(report.excludedCasesByReason()).containsEntry(RubricSimulationService.MODEL_ANSWER_UNAVAILABLE, 1);
        assertThat(report.caseDiffs().get(1).excludedFromReplay()).isTrue();
        assertThat(report.caseDiffs().get(1).exclusionReason()).isEqualTo(RubricSimulationService.MODEL_ANSWER_UNAVAILABLE);
    }

    @Test
    @DisplayName("N4.3: Jev Score [0, 0.14, 0.86] computes E=1.86 & normalized 93/100 with separate confidence; reversed legend is rejected")
    void n4_3_jevScoreExpectedValueNormalizedScoreSeparateConfidenceAndReversedLegendRejected() {
        RubricSimulationService service = newService(null);

        RubricQuestion scoreQ = new RubricQuestion("readiness", QuestionKind.SCORE, "Buyer readiness",
                BigDecimal.ONE, true, THREE_LEVELS, List.of(), List.of("account_arr"));
        RubricVersionRecord active = packageRecord("readiness", 1, RubricStatus.ACTIVE, List.of(scoreQ), List.of());
        RubricVersionRecord candidate = packageRecord("readiness", 2, RubricStatus.TESTED, List.of(scoreQ), List.of());

        String validDigest = RubricSimulationService.computeLegendDigest(THREE_LEVELS);
        List<BigDecimal> jevProbs = List.of(BigDecimal.ZERO, new BigDecimal("0.14"), new BigDecimal("0.86"));

        RecordedCaseFixture originalCase = new RecordedCaseFixture(
                "case-jev-orig", "OPPORTUNITY", "opp-1", CaseCategory.STANDARD,
                FIXED_NOW.minusSeconds(600), List.of(), ProviderKind.JEV, true, null,
                List.of(new RecordedScoreFixture(
                        "readiness",
                        List.of("0", "1", "2"),
                        List.of("Low", "Medium", "High"),
                        validDigest,
                        jevProbs,
                        null,
                        "jev-v2", "resp-orig", new BigDecimal("0.01"), 90L)),
                List.of(), List.of(), List.of(),
                false, null, false, new BigDecimal("0.01"), 90L);

        RubricSimulationReport okReport = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("readiness", active, candidate, List.of(originalCase), List.of()));

        assertThat(okReport.promotionBlocked()).isFalse();
        ScoreReplayBreakdown okBreakdown = okReport.caseDiffs().get(0).scoreBreakdowns().get(0);
        assertThat(okBreakdown.legendValid()).isTrue();
        assertThat(okBreakdown.expectedValue()).isEqualByComparingTo("1.86");
        assertThat(okBreakdown.normalizedScore()).isEqualByComparingTo("93");
        assertThat(okBreakdown.providerConfidence()).isNull();
        assertThat(okBreakdown.derivedCertainty()).isEqualByComparingTo("0.720000");
        assertThat(okBreakdown.confidenceSemantics()).isEqualTo(ConfidenceSemantics.DERIVED);

        // Now reverse the associated level descriptions: ["High", "Medium", "Low"] -> MUST reject!
        RecordedCaseFixture reversedLegendCase = new RecordedCaseFixture(
                "case-jev-reversed", "OPPORTUNITY", "opp-1", CaseCategory.CONTRADICTION,
                FIXED_NOW.minusSeconds(600), List.of(), ProviderKind.JEV, true, null,
                List.of(new RecordedScoreFixture(
                        "readiness",
                        List.of("0", "1", "2"),
                        List.of("High", "Medium", "Low"),
                        null,
                        jevProbs,
                        null,
                        "jev-v2", "resp-rev", new BigDecimal("0.01"), 90L)),
                List.of(), List.of(), List.of(),
                false, null, false, new BigDecimal("0.01"), 90L);

        RubricSimulationReport rejectedReport = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("readiness", active, candidate, List.of(reversedLegendCase), List.of()));

        assertThat(rejectedReport.promotionBlocked()).isTrue();
        assertThat(rejectedReport.blockReason()).isEqualTo(RubricSimulationService.LEGEND_DESCRIPTION_MISMATCH);
        CaseSimulationDiff diff = rejectedReport.caseDiffs().get(0);
        assertThat(diff.candidateStatus()).isEqualTo(EvaluationStatus.INVALID);
        assertThat(diff.scoreBreakdowns().get(0).legendValid()).isFalse();
        assertThat(diff.scoreBreakdowns().get(0).legendError())
                .isEqualTo(RubricSimulationService.LEGEND_DESCRIPTION_MISMATCH);
    }

    @Test
    @DisplayName("N4: provider-specific recorded fixture checks cover near-limit, serialization, version drift, modality rejection, mixed questions, and reported usage")
    void n4_providerSpecificRecordedFixtureChecks() {
        RubricSimulationService service = newService(null);
        RubricQuestion scoreQ = new RubricQuestion("readiness", QuestionKind.SCORE, "Buyer readiness",
                BigDecimal.ONE, true, THREE_LEVELS, List.of(), List.of("account_arr"));
        RubricVersionRecord active = packageRecord("readiness", 1, RubricStatus.ACTIVE, List.of(scoreQ), List.of());
        RubricVersionRecord candidate = packageRecord("readiness", 2, RubricStatus.TESTED, List.of(scoreQ), List.of());

        List<ProviderFixtureCheckInput> checks = List.of(
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.NEAR_LIMIT_REQUEST, ProviderKind.JEV,
                        4000, 10, null, null, null, List.of(), null),
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.STATE_SERIALIZATION, ProviderKind.JEV,
                        0, 0, null, null, null, List.of(), null),
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.VERSION_DRIFT, ProviderKind.GEMINI,
                        0, 0, "gemini-2.5-pro", "rel-gem-2027-UNAPPROVED", null, List.of(), null),
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.MODALITY_REJECTION, ProviderKind.JEV,
                        0, 0, null, null, "MULTIMODAL_MEDIA", List.of(), null),
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.MIXED_QUESTIONS, ProviderKind.JEV,
                        0, 0, null, null, null, List.of(QuestionKind.CHOICE, QuestionKind.NOUL, QuestionKind.SCORE), null),
                new ProviderFixtureCheckInput(ProviderFixtureCheckKind.REPORTED_USAGE, ProviderKind.GEMINI,
                        0, 0, null, null, null, List.of(), new BigDecimal("0.042500")));

        RubricSimulationReport report = service.simulate(
                TENANT, "alice",
                new RubricSimulationRequest("readiness", active, candidate, List.of(), checks));

        Map<ProviderFixtureCheckKind, ProviderFixtureCheckResult> byKind = report.providerFixtureChecks().stream()
                .collect(java.util.stream.Collectors.toMap(ProviderFixtureCheckResult::checkKind, r -> r));

        assertThat(byKind.get(ProviderFixtureCheckKind.NEAR_LIMIT_REQUEST).passed()).isTrue();
        assertThat(byKind.get(ProviderFixtureCheckKind.STATE_SERIALIZATION).passed()).isTrue();
        assertThat(byKind.get(ProviderFixtureCheckKind.VERSION_DRIFT).passed()).isFalse();
        assertThat(byKind.get(ProviderFixtureCheckKind.VERSION_DRIFT).code()).isEqualTo("VERSION_DRIFT_DETECTED");
        assertThat(byKind.get(ProviderFixtureCheckKind.MODALITY_REJECTION).passed()).isFalse();
        assertThat(byKind.get(ProviderFixtureCheckKind.MODALITY_REJECTION).code())
                .isEqualTo(RubricSimulationService.MODALITY_NOT_SUPPORTED);
        assertThat(byKind.get(ProviderFixtureCheckKind.MIXED_QUESTIONS).passed()).isTrue();
        assertThat(byKind.get(ProviderFixtureCheckKind.REPORTED_USAGE).passed()).isTrue();
    }
}
