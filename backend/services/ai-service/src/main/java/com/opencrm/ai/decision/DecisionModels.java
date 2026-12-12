package com.opencrm.ai.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Domain models for versioned decision rubrics (DRG-1069), provider-neutral Jev/Gemini
 * decision evaluation (DRG-1070), and deterministic scoring/abstention (DRG-1071).
 */
public final class DecisionModels {

    private DecisionModels() {
    }

    public enum RubricStatus {
        DRAFT,
        TESTED,
        APPROVED,
        ACTIVE,
        RETIRED
    }

    public enum ProviderKind {
        JEV,
        GEMINI
    }

    public enum QuestionKind {
        CHOICE,
        NOUL,
        SCORE
    }

    public enum EvaluationStatus {
        EVALUATED,
        ABSTAINED,
        INVALID,
        UNAVAILABLE
    }

    public enum ConfidenceSemantics {
        PROVIDER_REPORTED,
        DERIVED,
        NONE
    }

    public record RubricLevel(String anchorId, String label) {
    }

    public record RubricQuestion(
            String questionId,
            QuestionKind kind,
            String prompt,
            BigDecimal weight,
            boolean required,
            List<RubricLevel> levels,
            List<String> options,
            List<String> featureRefs) {
    }

    public record HardRule(String ruleId, String expression, String owner) {
    }

    public record CapabilityProfile(
            Set<ProviderKind> permittedProviders,
            Map<ProviderKind, String> pinnedModels,
            int maxBatchQuestions,
            int maxTokenBudget,
            Map<ProviderKind, String> approvedReleaseIds) {

        public CapabilityProfile {
            approvedReleaseIds = approvedReleaseIds == null ? Map.of() : Map.copyOf(approvedReleaseIds);
        }

        public CapabilityProfile(
                Set<ProviderKind> permittedProviders,
                Map<ProviderKind, String> pinnedModels,
                int maxBatchQuestions,
                int maxTokenBudget) {
            this(permittedProviders, pinnedModels, maxBatchQuestions, maxTokenBudget, Map.of());
        }
    }

    public record RubricDefinition(
            String rubricKey,
            String description,
            List<RubricQuestion> questions,
            List<HardRule> sharedHardRules,
            Set<String> approvedFeatures) {
    }

    public record ValidationError(
            String field,
            String questionId,
            String constraint,
            String message) {
    }

    public record RubricVersionRecord(
            UUID id,
            String tenantId,
            String rubricKey,
            int versionNumber,
            RubricStatus status,
            String authorId,
            String approverId,
            String packageDigestSha256,
            RubricDefinition definition,
            CapabilityProfile capabilityProfile,
            String parentSharedHardRulesHash,
            Instant createdAt,
            Instant approvedAt,
            Instant activatedAt,
            Instant retiredAt) {
    }

    public record QuestionInput(
            String questionId,
            String scopeId,
            String subjectContext,
            int estimatedTokens) {
    }

    public record MandatoryControlResult(
            String controlId,
            boolean passed,
            String owner,
            String failureReason) {
    }

    public record DecisionEvaluationRequest(
            UUID rubricVersionId,
            String scopeId,
            String correlationId,
            List<QuestionInput> questions,
            List<MandatoryControlResult> mandatoryControls) {
    }

    public record ChoiceResponse(
            String questionId,
            String selectedOption,
            Map<String, BigDecimal> optionProbabilities,
            BigDecimal providerConfidence,
            String modelId,
            String responseId,
            BigDecimal costUnits) {
    }

    public record NoulResponse(
            String questionId,
            BigDecimal probabilityOfYes,
            BigDecimal providerConfidence,
            String modelId,
            String responseId,
            BigDecimal costUnits) {
    }

    public record ScoreResponse(
            String questionId,
            List<String> returnedLevelOrder,
            List<BigDecimal> levelProbabilities,
            BigDecimal reportedScore,
            BigDecimal providerConfidence,
            String modelId,
            String responseId,
            BigDecimal costUnits) {
    }

    public record RawEvaluationPayload(
            ProviderKind provider,
            String observedModel,
            String providerResponseId,
            BigDecimal costUnits,
            List<ChoiceResponse> choiceResponses,
            List<NoulResponse> noulResponses,
            List<ScoreResponse> scoreResponses,
            String observedReleaseId,
            boolean releaseObservedDirectly) {

        public RawEvaluationPayload(
                ProviderKind provider,
                String observedModel,
                String providerResponseId,
                BigDecimal costUnits,
                List<ChoiceResponse> choiceResponses,
                List<NoulResponse> noulResponses,
                List<ScoreResponse> scoreResponses) {
            this(provider, observedModel, providerResponseId, costUnits,
                    choiceResponses, noulResponses, scoreResponses, null, false);
        }
    }

    public record CriterionContribution(
            String questionId,
            BigDecimal criterionScore,
            BigDecimal weight,
            BigDecimal weightedContribution) {
    }

    public record NoulAssessment(
            String questionId,
            BigDecimal probabilityOfYes,
            BigDecimal providerConfidence,
            BigDecimal derivedCertainty,
            ConfidenceSemantics confidenceSemantics,
            boolean recommended,
            String outcome) {
    }

    public record ChoiceAssessment(
            String questionId,
            EvaluationStatus status,
            String recommendedOption,
            String providerReportedKey,
            String abstentionReason,
            Map<String, BigDecimal> optionProbabilities) {
    }

    public record DecisionEvaluationResult(
            UUID runId,
            String tenantId,
            UUID rubricVersionId,
            ProviderKind provider,
            String requestedModel,
            String observedModel,
            EvaluationStatus status,
            String reasonCode,
            BigDecimal weightedPriorityIndex,
            List<CriterionContribution> contributions,
            List<NoulAssessment> noulAssessments,
            List<ChoiceAssessment> choiceAssessments,
            boolean blockedByMandatoryControl,
            List<MandatoryControlResult> failedMandatoryControls,
            ConfidenceSemantics confidenceSemantics,
            List<String> sanitizedDiagnostics,
            String correlationId,
            String providerResponseId,
            BigDecimal costUnits,
            int attemptCount,
            Instant createdAt,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId,
            boolean releaseQuarantined,
            String quarantineReason) {

        public DecisionEvaluationResult(
                UUID runId,
                String tenantId,
                UUID rubricVersionId,
                ProviderKind provider,
                String requestedModel,
                String observedModel,
                EvaluationStatus status,
                String reasonCode,
                BigDecimal weightedPriorityIndex,
                List<CriterionContribution> contributions,
                List<NoulAssessment> noulAssessments,
                List<ChoiceAssessment> choiceAssessments,
                boolean blockedByMandatoryControl,
                List<MandatoryControlResult> failedMandatoryControls,
                ConfidenceSemantics confidenceSemantics,
                List<String> sanitizedDiagnostics,
                String correlationId,
                String providerResponseId,
                BigDecimal costUnits,
                int attemptCount,
                Instant createdAt) {
            this(runId, tenantId, rubricVersionId, provider, requestedModel, observedModel,
                    status, reasonCode, weightedPriorityIndex, contributions, noulAssessments,
                    choiceAssessments, blockedByMandatoryControl, failedMandatoryControls,
                    confidenceSemantics, sanitizedDiagnostics, correlationId, providerResponseId,
                    costUnits, attemptCount, createdAt,
                    requestedModel, observedModel, null, null, false, null);
        }

        public boolean requalificationRequired() {
            return releaseQuarantined;
        }

        public boolean cacheReusable() {
            return !releaseQuarantined && status == EvaluationStatus.EVALUATED;
        }
    }

    public record EvaluationRunAuditRow(
            UUID id,
            String tenantId,
            UUID rubricVersionId,
            String provider,
            String requestedModel,
            String observedModel,
            String criteriaOrderJson,
            String distributionJson,
            BigDecimal probabilityOfYes,
            BigDecimal providerConfidence,
            BigDecimal derivedCertainty,
            ConfidenceSemantics confidenceSemantics,
            EvaluationStatus status,
            String correlationId,
            String providerResponseId,
            BigDecimal costUnits,
            int attemptCount,
            Instant createdAt,
            String requestedModelId,
            String returnedModelId,
            String approvedReleaseId,
            String observedReleaseId,
            boolean releaseQuarantined,
            String quarantineReason) {

        public EvaluationRunAuditRow(
                UUID id,
                String tenantId,
                UUID rubricVersionId,
                String provider,
                String requestedModel,
                String observedModel,
                String criteriaOrderJson,
                String distributionJson,
                BigDecimal probabilityOfYes,
                BigDecimal providerConfidence,
                BigDecimal derivedCertainty,
                ConfidenceSemantics confidenceSemantics,
                EvaluationStatus status,
                String correlationId,
                String providerResponseId,
                BigDecimal costUnits,
                int attemptCount,
                Instant createdAt) {
            this(id, tenantId, rubricVersionId, provider, requestedModel, observedModel,
                    criteriaOrderJson, distributionJson, probabilityOfYes, providerConfidence,
                    derivedCertainty, confidenceSemantics, status, correlationId, providerResponseId,
                    costUnits, attemptCount, createdAt,
                    requestedModel, observedModel, null, null, false, null);
        }
    }

    public record CreateRubricDraftCommand(
            RubricDefinition definition,
            CapabilityProfile capabilityProfile,
            UUID parentVersionId) {
    }

    public record RollbackRubricCommand(int targetVersionNumber) {
    }
}
