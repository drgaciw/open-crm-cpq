package com.opencrm.ai.decision;

import com.opencrm.ai.decision.OutcomeValidationModels.BusinessOutcome;
import com.opencrm.ai.decision.OutcomeValidationModels.EvaluationProvider;
import com.opencrm.ai.decision.OutcomeValidationModels.GroupedMetricsRow;
import com.opencrm.ai.decision.OutcomeValidationModels.GuardrailAuditRecord;
import com.opencrm.ai.decision.OutcomeValidationModels.InputModality;
import com.opencrm.ai.decision.OutcomeValidationModels.ModelAdvice;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeObservation;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationReport;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationRequest;
import com.opencrm.ai.decision.OutcomeValidationModels.ProfileGuardrailAction;
import com.opencrm.ai.decision.OutcomeValidationModels.ProviderMetricSummary;
import com.opencrm.ai.decision.OutcomeValidationModels.ReviewerDisposition;
import com.opencrm.ai.decision.OutcomeValidationModels.SegmentGuardrail;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-1073 (Decision N5: N5.1..N5.4) business outcome validation, matched provider comparison,
 * no-model deterministic baseline retention, critical segment guardrails, and grouped reporting tests.
 */
@Tag("unit")
@DisplayName("DRG-1073 (N5.1..N5.4) business outcome validation & matched provider comparison")
class OutcomeValidationServiceTest {

    private static final Instant AS_OF = Instant.parse("2026-12-09T12:00:00Z");
    private static final String TENANT = "11111111-1111-4111-8111-111111111111";

    private OutcomeValidationService newService(DecisionGovernanceRepository repo) {
        @SuppressWarnings("unchecked")
        ObjectProvider<DecisionGovernanceRepository> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(repo);
        return new OutcomeValidationService(provider, Clock.fixed(AS_OF, ZoneOffset.UTC));
    }

    private OutcomeObservation obs(
            String caseId,
            EvaluationProvider provider,
            InputModality modality,
            String segment,
            boolean advisedPositive,
            String advisedProb,
            boolean abstained,
            ReviewerDisposition disposition,
            String bindingDecision,
            BusinessOutcome outcome,
            int ageDays,
            int windowDays,
            String cost) {
        Instant advisedAt = AS_OF.minus(Duration.ofDays(ageDays));
        Instant maturedAt = (outcome != BusinessOutcome.PENDING && ageDays >= windowDays)
                ? advisedAt.plus(Duration.ofDays(windowDays))
                : null;
        return new OutcomeObservation(
                UUID.randomUUID(),
                TENANT,
                caseId,
                "deal-priority",
                "/api/v1/ai/decisions/evaluate",
                "v2",
                "q-win-propensity",
                modality,
                provider,
                segment,
                new ModelAdvice(advisedPositive, advisedProb == null ? null : new BigDecimal(advisedProb),
                        abstained, advisedPositive ? "PRIORITIZE" : "DEFER"),
                disposition,
                bindingDecision,
                outcome,
                advisedAt,
                windowDays,
                maturedAt,
                new BigDecimal(cost),
                120L);
    }

    @Test
    @DisplayName("N5.1: accepted suggestion that loses opportunity counts 1 accepted & 1 loss separately; immature case excluded with pendingMatureCount=1")
    void n5_1_acceptedSuggestionAndLossCountedSeparatelyAndImmatureExcluded() {
        OutcomeValidationService service = newService(null);

        OutcomeObservation acceptedThenLost = obs(
                "opp-1", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "MID_MARKET",
                true, "0.80", false,
                ReviewerDisposition.ACCEPTED, "PURSUE_OPPORTUNITY", BusinessOutcome.LOST,
                45, 30, "0.02");

        OutcomeObservation immatureOpen = obs(
                "opp-2", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "MID_MARKET",
                true, "0.75", false,
                ReviewerDisposition.PENDING, "OPEN_REVIEW", BusinessOutcome.PENDING,
                5, 30, "0.02");

        OutcomeValidationReport report = service.validate(
                TENANT, "reviewer-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v2", "policy-v1", "reviewer-1", AS_OF,
                        List.of(acceptedThenLost, immatureOpen), List.of(), false));

        var summary = report.dispositionAndOutcome();
        assertThat(summary.totalObservations()).isEqualTo(2);
        assertThat(summary.matureObservationCount()).isEqualTo(1);
        assertThat(summary.pendingMatureCount()).isEqualTo(1);
        assertThat(summary.acceptedRecommendationCount()).isEqualTo(1);
        assertThat(summary.lossCount()).isEqualTo(1);
        assertThat(summary.positiveOutcomeCount()).isZero();
        assertThat(summary.maturePositiveRate()).isEqualByComparingTo("0.0000");
    }

    @Test
    @DisplayName("N5.2: classifier mirroring deterministic rule with added cost and zero improvement retains deterministic baseline (NO_MODEL_WINNER)")
    void n5_2_classifierMirroringDeterministicRuleRetainsBaseline() {
        OutcomeValidationService service = newService(null);

        List<OutcomeObservation> observations = List.of(
                // Case 1: both predict positive, outcome WON
                obs("c1", EvaluationProvider.DETERMINISTIC_RULE, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "1.00", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.00"),
                obs("c1", EvaluationProvider.JEV, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "0.85", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.05"),
                // Case 2: both predict positive, outcome LOST (identical error!)
                obs("c2", EvaluationProvider.DETERMINISTIC_RULE, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "1.00", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.LOST, 40, 30, "0.00"),
                obs("c2", EvaluationProvider.JEV, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "0.80", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.LOST, 40, 30, "0.05"),
                // Case 3: both predict negative, outcome LOST
                obs("c3", EvaluationProvider.DETERMINISTIC_RULE, InputModality.STRUCTURED_ONLY, "SMB",
                        false, "0.00", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.LOST, 40, 30, "0.00"),
                obs("c3", EvaluationProvider.JEV, InputModality.STRUCTURED_ONLY, "SMB",
                        false, "0.15", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.LOST, 40, 30, "0.05"),
                // Case 4: both predict positive, outcome WON
                obs("c4", EvaluationProvider.DETERMINISTIC_RULE, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "1.00", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.00"),
                obs("c4", EvaluationProvider.JEV, InputModality.STRUCTURED_ONLY, "SMB",
                        true, "0.90", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.05"));

        OutcomeValidationReport report = service.validate(
                TENANT, "reviewer-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v2-jev", "rule-v1", "reviewer-1", AS_OF,
                        observations, List.of(), false));

        assertThat(report.providerComparison().matchedCohortDenominator()).isEqualTo(4);
        assertThat(report.providerComparison().winner()).isEqualTo(EvaluationProvider.DETERMINISTIC_RULE);
        assertThat(report.providerComparison().winnerDecisionCode()).isEqualTo(OutcomeValidationService.NO_MODEL_WINNER);
        assertThat(report.guardrailAction()).isEqualTo(ProfileGuardrailAction.RETAIN_BASELINE);
        assertThat(report.immutableGuardrailAudit().reasonCode())
                .isEqualTo(OutcomeValidationService.RETAIN_BASELINE_NO_IMPROVEMENT);
    }

    @Test
    @DisplayName("N5.3: candidate improving overall average but breaching Enterprise critical segment guardrail reverts and preserves immutable audit evidence")
    void n5_3_criticalSegmentBreachRevertsOrBlocksAndPreservesImmutableEvidence() {
        DecisionGovernanceRepository repo = mock(DecisionGovernanceRepository.class);
        OutcomeValidationService service = newService(repo);

        List<OutcomeObservation> observations = new ArrayList<>();
        // SMB (8 cases): baseline 4/8 = 0.50, candidate JEV 8/8 = 1.00
        for (int i = 1; i <= 8; i++) {
            boolean baseCorrect = i <= 4;
            observations.add(obs("smb-" + i, EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "SMB",
                    baseCorrect, baseCorrect ? "0.90" : "0.10", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.00"));
            observations.add(obs("smb-" + i, EvaluationProvider.JEV, InputModality.TEXT_ONLY, "SMB",
                    true, "0.92", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.02"));
        }
        // ENTERPRISE (4 cases): baseline 4/4 = 1.00, candidate JEV 2/4 = 0.50 -> breaches floor 0.85 & maxDrift 0.05!
        for (int i = 1; i <= 4; i++) {
            boolean candCorrect = i <= 2;
            observations.add(obs("ent-" + i, EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "ENTERPRISE",
                    true, "0.95", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.00"));
            observations.add(obs("ent-" + i, EvaluationProvider.JEV, InputModality.TEXT_ONLY, "ENTERPRISE",
                    candCorrect, candCorrect ? "0.85" : "0.20", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.02"));
        }

        List<SegmentGuardrail> guardrails = List.of(
                new SegmentGuardrail("ENTERPRISE", new BigDecimal("0.85"), new BigDecimal("0.05"), 4));

        // Active profile -> REVERTED
        OutcomeValidationReport activeRevert = service.validate(
                TENANT, "rev-lead-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v3-candidate", "policy-prod-v2", "rev-lead-1", AS_OF,
                        observations, guardrails, true));

        assertThat(activeRevert.guardrailAction()).isEqualTo(ProfileGuardrailAction.REVERTED);
        GuardrailAuditRecord audit = activeRevert.immutableGuardrailAudit();
        assertThat(audit.breachedSegment()).isEqualTo("ENTERPRISE");
        assertThat(audit.segmentSampleSize()).isEqualTo(4);
        assertThat(audit.responsibleReviewer()).isEqualTo("rev-lead-1");
        assertThat(audit.priorPolicyReference()).isEqualTo("policy-prod-v2");
        assertThat(audit.reasonCode()).isEqualTo(OutcomeValidationService.CRITICAL_SEGMENT_GUARDRAIL_BREACHED);
        assertThat(audit.evidence()).containsKeys("overallBaselineQuality", "overallCandidateQuality", "segmentResults");
        // Overall average improved (0.6667 -> 0.8333) yet Enterprise guardrail forced revert
        assertThat((BigDecimal) audit.evidence().get("overallCandidateQuality"))
                .isGreaterThan((BigDecimal) audit.evidence().get("overallBaselineQuality"));

        verify(repo).appendGuardrailAudit(any(GuardrailAuditRecord.class));

        // Non-active candidate -> EXPANSION_BLOCKED
        OutcomeValidationReport blockedExpansion = service.validate(
                TENANT, "rev-lead-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v3-candidate", "policy-prod-v2", "rev-lead-1", AS_OF,
                        observations, guardrails, false));
        assertThat(blockedExpansion.guardrailAction()).isEqualTo(ProfileGuardrailAction.EXPANSION_BLOCKED);

        // A second model is perfect on Enterprise, but weaker overall than the winner.
        // Pooling both models would pass a 0.70 floor and 0.30 maximum drift.
        for (int i = 1; i <= 8; i++) {
            observations.add(obs("smb-" + i, EvaluationProvider.GEMINI, InputModality.TEXT_ONLY, "SMB",
                    i == 1, "0.50", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.03"));
        }
        for (int i = 1; i <= 4; i++) {
            observations.add(obs("ent-" + i, EvaluationProvider.GEMINI, InputModality.TEXT_ONLY, "ENTERPRISE",
                    true, "0.90", false,
                    ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.03"));
        }
        var masked = service.validate(TENANT, "rev-lead-1", new OutcomeValidationRequest(
                "deal-priority", "v3-candidate", "policy-prod-v2", "rev-lead-1", AS_OF, observations,
                List.of(new SegmentGuardrail("ENTERPRISE", new BigDecimal("0.70"), new BigDecimal("0.30"), 4)), true));
        assertThat(masked.providerComparison().winner()).isEqualTo(EvaluationProvider.JEV);
        assertThat(masked.guardrailAction()).isEqualTo(ProfileGuardrailAction.REVERTED);
        assertThat(masked.immutableGuardrailAudit().segmentSampleSize()).isEqualTo(4);
    }

    @Test
    @DisplayName("N5.4: Gemini document/media-backed run excluded from matched comparison, reported separately with both denominators, requiring evidence review")
    void n5_4_geminiMediaRunExcludedFromMatchedComparisonAndReportedSeparately() {
        OutcomeValidationService service = newService(null);

        List<OutcomeObservation> observations = List.of(
                // Matched TEXT_ONLY cases (denominator = 2)
                obs("c1", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "ENTERPRISE",
                        true, "0.85", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.01"),
                obs("c1", EvaluationProvider.GEMINI, InputModality.TEXT_ONLY, "ENTERPRISE",
                        true, "0.88", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.04"),
                obs("c2", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "ENTERPRISE",
                        false, "0.20", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.LOST, 40, 30, "0.01"),
                obs("c2", EvaluationProvider.GEMINI, InputModality.TEXT_ONLY, "ENTERPRISE",
                        false, "0.25", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.LOST, 40, 30, "0.04"),
                // Gemini-only MULTIMODAL_MEDIA run (absent from Jev -> excluded from matched comparison, denominator = 1)
                obs("c3-media", EvaluationProvider.GEMINI, InputModality.MULTIMODAL_MEDIA, "ENTERPRISE",
                        true, "0.95", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.12"));

        OutcomeValidationReport report = service.validate(
                TENANT, "reviewer-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v2-gemini", "jev-v1", "reviewer-1", AS_OF,
                        observations, List.of(), false));

        var comp = report.providerComparison();
        assertThat(comp.matchedCohortDenominator()).isEqualTo(2);
        assertThat(comp.mediaCohortDenominator()).isEqualTo(1);
        assertThat(comp.excludedMediaRunCount()).isEqualTo(1);
        assertThat(comp.providerReplacementRequiresEvidenceReview()).isTrue();
        assertThat(comp.exclusionNotes()).isNotEmpty();

        assertThat(comp.matchedProviderMetrics())
                .extracting(ProviderMetricSummary::provider, ProviderMetricSummary::sampleSize)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(EvaluationProvider.JEV, 2),
                        org.assertj.core.groups.Tuple.tuple(EvaluationProvider.GEMINI, 2));

        assertThat(comp.mediaOnlyCohortMetrics())
                .extracting(ProviderMetricSummary::provider, ProviderMetricSummary::sampleSize)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(EvaluationProvider.GEMINI, 1));
    }

    @Test
    @DisplayName("N5: grouped reporting returns calibration (Brier), cost, abstentions, and coverage by route, version, modality, and question")
    void n5_groupedReportingByRouteVersionModalityAndQuestion() {
        OutcomeValidationService service = newService(null);

        List<OutcomeObservation> observations = List.of(
                obs("c1", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "SMB",
                        true, "0.80", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.015"),
                obs("c2", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "SMB",
                        false, null, true, ReviewerDisposition.NOT_REVIEWED, "MANUAL", BusinessOutcome.LOST, 40, 30, "0.010"),
                obs("c3", EvaluationProvider.GEMINI, InputModality.TEXT_AND_DOCUMENT, "ENTERPRISE",
                        true, "0.90", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.080"));

        OutcomeValidationReport report = service.validate(
                TENANT, "reviewer-1",
                new OutcomeValidationRequest(
                        "deal-priority", "v2", "policy-v1", "reviewer-1", AS_OF,
                        observations, List.of(), false));

        assertThat(report.groupedMetrics()).hasSize(2);
        GroupedMetricsRow textRow = report.groupedMetrics().stream()
                .filter(r -> r.modality() == InputModality.TEXT_ONLY)
                .findFirst().orElseThrow();
        assertThat(textRow.routeKey()).isEqualTo("/api/v1/ai/decisions/evaluate");
        assertThat(textRow.rubricVersion()).isEqualTo("v2");
        assertThat(textRow.questionId()).isEqualTo("q-win-propensity");
        assertThat(textRow.totalCount()).isEqualTo(2);
        assertThat(textRow.matureCount()).isEqualTo(2);
        assertThat(textRow.abstentionCount()).isEqualTo(1);
        assertThat(textRow.coverageRate()).isEqualByComparingTo("0.5000");
        // (0.80 - 1.0)^2 = 0.040000
        assertThat(textRow.calibrationBrierScore()).isEqualByComparingTo("0.040000");
        assertThat(textRow.totalCostUnits()).isEqualByComparingTo("0.025000");

        GroupedMetricsRow docRow = report.groupedMetrics().stream()
                .filter(r -> r.modality() == InputModality.TEXT_AND_DOCUMENT)
                .findFirst().orElseThrow();
        assertThat(docRow.coverageRate()).isEqualByComparingTo("1.0000");
        // (0.90 - 1.0)^2 = 0.010000
        assertThat(docRow.calibrationBrierScore()).isEqualByComparingTo("0.010000");
        assertThat(docRow.totalCostUnits()).isEqualByComparingTo("0.080000");
    }

    @Test
    void promotionRequiresComparableMatureDeterministicEvidenceAndStrictLift() {
        var service = newService(null);
        var model = obs("c1", EvaluationProvider.JEV, InputModality.TEXT_ONLY, "ENTERPRISE",
                true, "0.85", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.WON, 40, 30, "0.01");
        var wrongRule = obs("c1", EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "ENTERPRISE",
                false, "0.15", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.WON, 40, 30, "0.00");
        var unmatchedRule = obs("c2", EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "ENTERPRISE",
                false, "0.15", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.WON, 40, 30, "0.00");
        var immatureRule = obs("c1", EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "ENTERPRISE",
                false, "0.15", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.WON, 5, 30, "0.00");

        var conflictingLabel = obs("c1", EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "ENTERPRISE",
                true, "0.95", false, ReviewerDisposition.ACCEPTED, "PURSUE", BusinessOutcome.LOST, 40, 30, "0.00");
        var conflictingSegment = obs("c1", EvaluationProvider.DETERMINISTIC_RULE, InputModality.TEXT_ONLY, "SMB",
                false, "0.15", false, ReviewerDisposition.DISMISSED, "DEFER", BusinessOutcome.WON, 40, 30, "0.00");

        for (List<OutcomeObservation> evidence : List.of(List.<OutcomeObservation>of(), List.of(model),
                List.of(model, conflictingLabel), List.of(model, conflictingSegment), List.of(model, unmatchedRule), List.of(model, immatureRule), List.of(model, model, wrongRule))) {
            var report = service.validate(TENANT, "reviewer-1", new OutcomeValidationRequest(
                    "deal-priority", "v2-jev", "rule-v1", "reviewer-1", AS_OF, evidence, List.of(), false));
            assertThat(report.guardrailAction()).isEqualTo(ProfileGuardrailAction.RETAIN_BASELINE);
            assertThat(report.providerComparison().winner()).isNull();
            assertThat(report.immutableGuardrailAudit().reasonCode())
                    .isEqualTo(OutcomeValidationService.INSUFFICIENT_MATCHED_DATA);
        }

        var report = service.validate(TENANT, "reviewer-1", new OutcomeValidationRequest(
                "deal-priority", "v2-jev", "rule-v1", "reviewer-1", AS_OF, List.of(model, wrongRule), List.of(), false));
        assertThat(report.guardrailAction()).isEqualTo(ProfileGuardrailAction.PROMOTED);
        assertThat(report.providerComparison().winner()).isEqualTo(EvaluationProvider.JEV);
        assertThat(report.providerComparison().providerReplacementRequiresEvidenceReview()).isTrue();

        var underSampled = service.validate(TENANT, "reviewer-1", new OutcomeValidationRequest(
                "deal-priority", "v2-jev", "rule-v1", "reviewer-1", AS_OF, List.of(model, wrongRule),
                List.of(new SegmentGuardrail("ENTERPRISE", null, null, 2)), false));
        assertThat(underSampled.guardrailAction()).isEqualTo(ProfileGuardrailAction.RETAIN_BASELINE);
        assertThat(underSampled.immutableGuardrailAudit().reasonCode())
                .isEqualTo(OutcomeValidationService.INSUFFICIENT_MATCHED_DATA);
    }

}
