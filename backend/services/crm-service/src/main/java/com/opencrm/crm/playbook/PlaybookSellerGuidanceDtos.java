package com.opencrm.crm.playbook;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-486 (BC-13-02, Decision A5.1 / A5.2) immutable DTOs for missing-fact playbook question
 * recommendations and seller response capture without mutating opportunity stage or pipeline totals.
 */
public final class PlaybookSellerGuidanceDtos {

    private PlaybookSellerGuidanceDtos() {
    }

    /**
     * Explicit representation of absent buyer evidence.
     * Unanswered or deferred facts stay MISSING_EVIDENCE or UNKNOWN — never coerced into negative observations.
     */
    public enum MissingFactStatus {
        MISSING_EVIDENCE,
        UNKNOWN
    }

    public enum SellerResponseOutcome {
        CONFIRMED_FACT,
        DEFERRED,
        EVIDENCE_REQUESTED,
        STILL_UNKNOWN
    }

    public record MissingFactInput(
            String factCode,
            MissingFactStatus status,
            int priority) {

        public MissingFactInput {
            Objects.requireNonNull(factCode, "factCode");
            if (factCode.isBlank()) {
                throw new IllegalArgumentException("factCode must not be blank");
            }
            if (status == null) {
                status = MissingFactStatus.MISSING_EVIDENCE;
            }
        }
    }

    public record PlaybookQuestionRecommendationRequest(
            Long playbookId,
            Long opportunityId,
            long opportunityRevision,
            String stageKey,
            List<MissingFactInput> missingFacts,
            Set<Long> completedStepIds) {
    }

    public record PlaybookQuestionRecommendation(
            String tenantId,
            Long playbookId,
            int playbookVersion,
            Long opportunityId,
            long opportunityRevision,
            String stage,
            Long stepId,
            Long questionId,
            String prompt,
            String targetedMissingFactCode,
            MissingFactStatus missingFactStatus,
            boolean negativeObservationImplied,
            boolean stageChanged,
            List<MissingFactInput> remainingMissingEvidence) {
    }

    public record RecordSellerPlaybookResponseRequest(
            Long playbookId,
            Long opportunityId,
            long opportunityRevision,
            String stageKey,
            Long stepId,
            Long questionId,
            String targetedMissingFactCode,
            SellerResponseOutcome responseOutcome,
            String responseDetail) {
    }

    public record SellerPlaybookResponseRecord(
            UUID responseId,
            String tenantId,
            Long opportunityId,
            long opportunityRevision,
            Long playbookId,
            int playbookVersion,
            Long stepId,
            Long questionId,
            String stageAtResponse,
            String targetedMissingFactCode,
            SellerResponseOutcome responseOutcome,
            MissingFactStatus resultingEvidenceStatus,
            boolean negativeObservationRecorded,
            String responseDetail,
            String actorId,
            Instant respondedAt,
            boolean stageChanged,
            boolean probabilityChanged,
            boolean weightedAmountChanged) {
    }
}
