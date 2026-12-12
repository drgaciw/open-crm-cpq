package com.opencrm.crm.deal;

import java.time.Instant;
import java.util.List;

/**
 * DRG-503 (A5.1 / A5.2) immutable DTOs for actionable seller qualification readiness.
 * Strictly separate from forecast win probabilities and weighted pipeline totals.
 */
public final class SellerReadinessDtos {

    private SellerReadinessDtos() {
    }

    public record ContributingFact(
            String code,
            String summary,
            int pointsAwarded,
            Instant observedAt) {
    }

    public record SellerReadinessAssessment(
            String targetType,
            Long targetId,
            String targetName,
            String horizon,
            int readinessScore,
            String readinessLabel,
            boolean calibratedOutcomeModelApproved,
            boolean forecastProbabilityUnchanged,
            String closeWonGuard,
            boolean acceptedQuoteLinked,
            long evidenceAgeDays,
            List<ContributingFact> contributingFacts,
            List<String> missingItems,
            String nextPlaybookQuestion) {
    }

    public record SellerReadinessResponse(
            String tenantId,
            String targetType,
            String horizon,
            String readinessLabel,
            boolean calibratedOutcomeModelApproved,
            boolean forecastProbabilityUnchanged,
            Integer readinessScore,
            Long evidenceAgeDays,
            List<ContributingFact> contributingFacts,
            List<String> missingItems,
            String nextPlaybookQuestion,
            String closeWonGuard,
            List<SellerReadinessAssessment> assessments,
            Instant evaluatedAt) {
    }
}
