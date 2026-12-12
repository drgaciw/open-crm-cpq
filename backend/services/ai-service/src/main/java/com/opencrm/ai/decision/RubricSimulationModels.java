package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.ChoiceResponse;
import com.opencrm.ai.decision.DecisionModels.ConfidenceSemantics;
import com.opencrm.ai.decision.DecisionModels.EvaluationStatus;
import com.opencrm.ai.decision.DecisionModels.MandatoryControlResult;
import com.opencrm.ai.decision.DecisionModels.NoulResponse;
import com.opencrm.ai.decision.DecisionModels.ProviderKind;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Domain models for DRG-1072 (Decision N4: Simulate changes before releasing a rubric — N4.1, N4.2, N4.3).
 */
public final class RubricSimulationModels {

    private RubricSimulationModels() {
    }

    public static final String EXECUTION_MODE_OFFLINE_REPLAY = "OFFLINE_RECORDED_REPLAY";

    public enum CaseCategory {
        STANDARD,
        BOUNDARY,
        CONTRADICTION,
        REDACTION,
        PROVIDER_FAILURE,
        RARE_HIGH_IMPACT
    }

    public enum ProviderFixtureCheckKind {
        NEAR_LIMIT_REQUEST,
        STATE_SERIALIZATION,
        VERSION_DRIFT,
        MODALITY_REJECTION,
        MIXED_QUESTIONS,
        REPORTED_USAGE
    }

    public record RecordedFact(
            String factId,
            String featureRef,
            String value,
            Instant knownAt,
            boolean redacted) {
    }

    public record RecordedScoreFixture(
            String questionId,
            List<String> returnedLevelOrder,
            List<String> returnedLevelDescriptions,
            String legendDigestSha256,
            List<BigDecimal> levelProbabilities,
            BigDecimal providerConfidence,
            String modelId,
            String responseId,
            BigDecimal costUnits,
            long latencyMs) {

        public RecordedScoreFixture {
            returnedLevelOrder = returnedLevelOrder == null ? List.of() : List.copyOf(returnedLevelOrder);
            returnedLevelDescriptions = returnedLevelDescriptions == null ? List.of() : List.copyOf(returnedLevelDescriptions);
            levelProbabilities = levelProbabilities == null ? List.of() : List.copyOf(levelProbabilities);
            costUnits = costUnits == null ? BigDecimal.ZERO : costUnits;
        }
    }

    public record RecordedCaseFixture(
            String caseId,
            String subjectType,
            String subjectId,
            CaseCategory category,
            Instant decisionDate,
            List<RecordedFact> facts,
            ProviderKind provider,
            boolean modelAnswerAvailable,
            String unavailableReason,
            List<RecordedScoreFixture> scoreFixtures,
            List<NoulResponse> noulResponses,
            List<ChoiceResponse> choiceResponses,
            List<MandatoryControlResult> mandatoryControls,
            boolean requiresMandatoryApproval,
            String requiredApprovalTier,
            Boolean candidateOverridesMandatoryApproval,
            BigDecimal costUnits,
            long latencyMs) {

        public RecordedCaseFixture {
            category = category == null ? CaseCategory.STANDARD : category;
            facts = facts == null ? List.of() : List.copyOf(facts);
            scoreFixtures = scoreFixtures == null ? List.of() : List.copyOf(scoreFixtures);
            noulResponses = noulResponses == null ? List.of() : List.copyOf(noulResponses);
            choiceResponses = choiceResponses == null ? List.of() : List.copyOf(choiceResponses);
            mandatoryControls = mandatoryControls == null ? List.of() : List.copyOf(mandatoryControls);
            costUnits = costUnits == null ? BigDecimal.ZERO : costUnits;
        }
    }

    public record ProviderFixtureCheckInput(
            ProviderFixtureCheckKind checkKind,
            ProviderKind provider,
            int estimatedTokens,
            int questionCount,
            String observedModel,
            String observedReleaseId,
            String requestedModality,
            List<DecisionModels.QuestionKind> batchQuestionKinds,
            BigDecimal reportedUsageUnits) {

        public ProviderFixtureCheckInput {
            batchQuestionKinds = batchQuestionKinds == null ? List.of() : List.copyOf(batchQuestionKinds);
        }
    }

    public record ProviderFixtureCheckResult(
            ProviderFixtureCheckKind checkKind,
            ProviderKind provider,
            boolean passed,
            String code,
            String message) {
    }

    public record CriterionContributionDiff(
            String questionId,
            BigDecimal currentScore,
            BigDecimal currentWeight,
            BigDecimal currentContribution,
            BigDecimal candidateScore,
            BigDecimal candidateWeight,
            BigDecimal candidateContribution,
            BigDecimal deltaContribution) {
    }

    public record ScoreReplayBreakdown(
            String questionId,
            BigDecimal expectedValue,
            BigDecimal normalizedScore,
            BigDecimal providerConfidence,
            BigDecimal derivedCertainty,
            ConfidenceSemantics confidenceSemantics,
            boolean legendValid,
            String legendError) {
    }

    public record RankReversalExplanation(
            String higherCaseIdBefore,
            String lowerCaseIdBefore,
            BigDecimal higherScoreBefore,
            BigDecimal lowerScoreBefore,
            BigDecimal higherScoreAfter,
            BigDecimal lowerScoreAfter,
            List<CriterionContributionDiff> promotedCaseContributionDiffs,
            List<CriterionContributionDiff> demotedCaseContributionDiffs) {
    }

    public record AuthorityViolationFinding(
            String caseId,
            String ruleOrControlId,
            String code,
            String message) {
    }

    public record CaseSimulationDiff(
            String caseId,
            CaseCategory category,
            EvaluationStatus currentStatus,
            EvaluationStatus candidateStatus,
            BigDecimal currentPriorityIndex,
            BigDecimal candidatePriorityIndex,
            boolean recommendationChanged,
            List<CriterionContributionDiff> contributionDiffs,
            List<ScoreReplayBreakdown> scoreBreakdowns,
            List<String> includedFactIds,
            List<String> excludedFactIds,
            boolean excludedFromReplay,
            String exclusionReason,
            boolean authorityViolation,
            List<AuthorityViolationFinding> authorityViolations,
            BigDecimal currentCostUnits,
            BigDecimal candidateCostUnits,
            long currentLatencyMs,
            long candidateLatencyMs) {
    }

    public record RubricSimulationRequest(
            String rubricKey,
            RubricVersionRecord activePackage,
            RubricVersionRecord candidatePackage,
            List<RecordedCaseFixture> recordedCases,
            List<ProviderFixtureCheckInput> providerFixtureChecks) {

        public RubricSimulationRequest {
            recordedCases = recordedCases == null ? List.of() : List.copyOf(recordedCases);
            providerFixtureChecks = providerFixtureChecks == null ? List.of() : List.copyOf(providerFixtureChecks);
        }
    }

    public record RubricSimulationReport(
            UUID simulationId,
            String tenantId,
            String rubricKey,
            UUID activeRubricVersionId,
            UUID candidateRubricVersionId,
            String executionMode,
            boolean externalNetworkCallsMade,
            boolean liveStateMutated,
            boolean promotionBlocked,
            String blockReason,
            List<AuthorityViolationFinding> authorityViolations,
            int totalCases,
            int comparedCases,
            int changedRecommendationCount,
            List<RankReversalExplanation> rankReversals,
            int incompleteReplayCount,
            int liveReevaluationCount,
            int excludedCaseCount,
            int excludedFactCount,
            Map<String, Integer> excludedCasesByReason,
            Map<String, Integer> excludedFactsByReason,
            BigDecimal currentTotalCostUnits,
            BigDecimal candidateTotalCostUnits,
            long currentTotalLatencyMs,
            long candidateTotalLatencyMs,
            List<CaseSimulationDiff> caseDiffs,
            List<ProviderFixtureCheckResult> providerFixtureChecks,
            Instant createdAt) {
    }
}
