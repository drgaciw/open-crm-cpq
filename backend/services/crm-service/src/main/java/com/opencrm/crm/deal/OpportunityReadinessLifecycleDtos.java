package com.opencrm.crm.deal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * DRG-485 (BC-13-01, Decision A5.1 / A5.2) immutable DTOs for opportunity lifecycle readiness separation
 * and revision-bound objective outcome capture.
 *
 * <p>Readiness scores are priority indices ({@code READINESS_INDEX}, 0..100) evaluated against a named
 * target and horizon. Until a calibrated outcome model is explicitly approved, they are never written as
 * forecast win probabilities and never alter weighted pipeline amounts.
 */
public final class OpportunityReadinessLifecycleDtos {

    public static final String READINESS_INDEX_LABEL = "READINESS_INDEX";
    public static final String CLOSE_WON_GUARD = "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE";

    private OpportunityReadinessLifecycleDtos() {
    }

    public enum ReadinessTargetOutcome {
        QUALIFICATION("QUALIFICATION", 30),
        FOLLOW_UP_USEFUL("FOLLOW_UP_USEFUL", 7);

        private final String code;
        private final int defaultHorizonDays;

        ReadinessTargetOutcome(String code, int defaultHorizonDays) {
            this.code = code;
            this.defaultHorizonDays = defaultHorizonDays;
        }

        public String code() {
            return code;
        }

        public int defaultHorizonDays() {
            return defaultHorizonDays;
        }
    }

    public enum ReadinessTrend {
        BASELINE,
        IMPROVING,
        STABLE,
        DECLINING
    }

    /**
     * Explicit separation between positive observed facts and missing evidence.
     * Missing evidence is never coerced into a negative observation or penalty.
     */
    public enum EvidenceClassification {
        OBSERVED_POSITIVE,
        MISSING_EVIDENCE
    }

    public enum ObjectiveOutcomeType {
        QUALIFIED,
        WON,
        LOST
    }

    public record ContributingFactItem(
            String factCode,
            EvidenceClassification classification,
            String summary,
            int pointsAwarded,
            Instant observedAt) {

        public ContributingFactItem {
            Objects.requireNonNull(factCode, "factCode");
            if (classification != EvidenceClassification.OBSERVED_POSITIVE) {
                throw new IllegalArgumentException("Contributing facts must be OBSERVED_POSITIVE");
            }
            if (pointsAwarded <= 0) {
                throw new IllegalArgumentException("Contributing facts must award positive points");
            }
        }
    }

    public record MissingEvidenceItem(
            String factCode,
            EvidenceClassification classification,
            String summary,
            String suggestedNextAction) {

        public MissingEvidenceItem {
            Objects.requireNonNull(factCode, "factCode");
            if (classification != EvidenceClassification.MISSING_EVIDENCE) {
                throw new IllegalArgumentException("Missing items must be classified as MISSING_EVIDENCE");
            }
        }
    }

    public record OpportunityReadinessSnapshot(
            UUID readinessEvaluationId,
            String tenantId,
            String targetType,
            Long targetId,
            String targetName,
            long opportunityRevision,
            String targetOutcome,
            int horizonDays,
            int readinessScore,
            String scoreLabel,
            boolean calibratedOutcomeModelApproved,
            boolean forecastProbabilityWritten,
            boolean weightedPipelineUnchanged,
            Integer opportunityProbabilityBefore,
            Integer opportunityProbabilityAfter,
            BigDecimal weightedAmountBefore,
            BigDecimal weightedAmountAfter,
            ReadinessTrend trend,
            Integer scoreDelta,
            Instant evidenceDate,
            long evidenceAgeDays,
            String advisorySignal,
            String closeWonGuard,
            boolean acceptedQuoteLinked,
            boolean closeWonPermitted,
            List<ContributingFactItem> contributingFacts,
            List<MissingEvidenceItem> missingItems,
            String suggestedNextAction,
            Instant evaluatedAt) {
    }

    public record ObjectiveOutcomeRequest(
            UUID readinessEvaluationId,
            ObjectiveOutcomeType outcomeType,
            String acceptedQuoteId,
            String lostReason,
            Instant occurredAt) {
    }

    public record ObjectiveOutcomeRecord(
            UUID outcomeId,
            String tenantId,
            UUID readinessEvaluationId,
            Long opportunityId,
            long originalOpportunityRevision,
            long recordedAtOpportunityRevision,
            int originalReadinessScore,
            String originalScoreLabel,
            String targetOutcome,
            int horizonDays,
            ObjectiveOutcomeType outcomeType,
            String acceptedQuoteId,
            String lostReason,
            String recordedBy,
            Instant occurredAt,
            Instant recordedAt) {
    }
}
