package com.opencrm.ai.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Domain models for DRG-1073 (Decision N5: Validate recommendations against business outcomes — N5.1..N5.4).
 */
public final class OutcomeValidationModels {

    private OutcomeValidationModels() {
    }

    public enum EvaluationProvider {
        DETERMINISTIC_RULE,
        JEV,
        GEMINI
    }

    public enum InputModality {
        TEXT_ONLY(false),
        STRUCTURED_ONLY(false),
        TEXT_AND_DOCUMENT(true),
        MULTIMODAL_MEDIA(true);

        private final boolean includesMediaOrDocument;

        InputModality(boolean includesMediaOrDocument) {
            this.includesMediaOrDocument = includesMediaOrDocument;
        }

        public boolean includesMediaOrDocument() {
            return includesMediaOrDocument;
        }
    }

    public enum ReviewerDisposition {
        ACCEPTED,
        DISMISSED,
        OVERRIDDEN,
        PENDING,
        NOT_REVIEWED
    }

    public enum BusinessOutcome {
        WON(true, false),
        LOST(false, true),
        QUALIFIED(true, false),
        DISQUALIFIED(false, true),
        CONVERTED(true, false),
        CHURNED(false, true),
        PENDING(false, false);

        private final boolean positive;
        private final boolean negative;

        BusinessOutcome(boolean positive, boolean negative) {
            this.positive = positive;
            this.negative = negative;
        }

        public boolean isPositive() {
            return positive;
        }

        public boolean isNegative() {
            return negative;
        }
    }

    public enum ProfileGuardrailAction {
        RETAIN_BASELINE,
        EXPANSION_BLOCKED,
        REVERTED,
        PROMOTED
    }

    /** Strictly separated model advice payload (never conflated with disposition, decision, or outcome). */
    public record ModelAdvice(
            boolean advisedPositive,
            BigDecimal advisedProbability,
            boolean abstained,
            String recommendedLabel) {
    }

    /**
     * Single business-outcome observation keeping model advice, reviewer disposition, binding decision,
     * and eventual business outcome in strictly separate fields.
     */
    public record OutcomeObservation(
            UUID id,
            String tenantId,
            String caseId,
            String useCase,
            String routeKey,
            String rubricVersion,
            String questionId,
            InputModality modality,
            EvaluationProvider provider,
            String segment,
            ModelAdvice modelAdvice,
            ReviewerDisposition reviewerDisposition,
            String bindingDecision,
            BusinessOutcome businessOutcome,
            Instant advisedAt,
            int observationWindowDays,
            Instant maturedAt,
            BigDecimal costUnits,
            long latencyMs) {

        public OutcomeObservation {
            costUnits = costUnits == null ? BigDecimal.ZERO : costUnits;
        }
    }

    public record SegmentGuardrail(
            String segment,
            BigDecimal minQualityScore,
            BigDecimal maxDrift,
            int minSampleSize) {
    }

    public record GuardrailAuditRecord(
            UUID id,
            String tenantId,
            String profileKey,
            String candidateVersion,
            String priorPolicyReference,
            ProfileGuardrailAction action,
            String breachedSegment,
            int segmentSampleSize,
            String responsibleReviewer,
            String reasonCode,
            Map<String, Object> evidence,
            Instant createdAt) {
    }

    public record DispositionAndOutcomeSummary(
            int totalObservations,
            int matureObservationCount,
            int pendingMatureCount,
            int acceptedRecommendationCount,
            int dismissedRecommendationCount,
            int positiveOutcomeCount,
            int lossCount,
            BigDecimal maturePositiveRate) {
    }

    public record ProviderMetricSummary(
            EvaluationProvider provider,
            int sampleSize,
            int evaluatedCount,
            int abstentionCount,
            BigDecimal coverageRate,
            BigDecimal accuracyRate,
            BigDecimal brierScore,
            BigDecimal totalCostUnits,
            BigDecimal avgCostUnits,
            BigDecimal avgLatencyMs) {
    }

    public record SegmentComparisonResult(
            String segment,
            int sampleSize,
            BigDecimal baselineQuality,
            BigDecimal candidateQuality,
            BigDecimal drift,
            boolean guardrailBreached,
            String breachReason) {
    }

    public record GroupedMetricsRow(
            String routeKey,
            String rubricVersion,
            InputModality modality,
            String questionId,
            int totalCount,
            int matureCount,
            int abstentionCount,
            BigDecimal coverageRate,
            BigDecimal calibrationBrierScore,
            BigDecimal totalCostUnits) {
    }

    public record MatchedProviderComparisonReport(
            int matchedCohortDenominator,
            int mediaCohortDenominator,
            int excludedMediaRunCount,
            List<ProviderMetricSummary> matchedProviderMetrics,
            List<ProviderMetricSummary> mediaOnlyCohortMetrics,
            EvaluationProvider winner,
            String winnerDecisionCode,
            boolean providerReplacementRequiresEvidenceReview,
            List<String> exclusionNotes) {
    }

    public record OutcomeValidationRequest(
            String profileKey,
            String candidateVersion,
            String priorPolicyReference,
            String responsibleReviewer,
            Instant asOf,
            List<OutcomeObservation> observations,
            List<SegmentGuardrail> segmentGuardrails,
            Boolean profileCurrentlyActive) {

        public OutcomeValidationRequest {
            observations = observations == null ? List.of() : List.copyOf(observations);
            segmentGuardrails = segmentGuardrails == null ? List.of() : List.copyOf(segmentGuardrails);
        }

        public boolean isProfileCurrentlyActive() {
            return Boolean.TRUE.equals(profileCurrentlyActive);
        }
    }

    public record OutcomeValidationReport(
            String tenantId,
            String profileKey,
            String candidateVersion,
            DispositionAndOutcomeSummary dispositionAndOutcome,
            MatchedProviderComparisonReport providerComparison,
            List<SegmentComparisonResult> segmentComparisons,
            ProfileGuardrailAction guardrailAction,
            GuardrailAuditRecord immutableGuardrailAudit,
            List<GroupedMetricsRow> groupedMetrics,
            Instant evaluatedAt) {
    }
}
