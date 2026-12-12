package com.opencrm.crm.recommendation;

import java.util.List;

/**
 * DRG-488 (A1.1): typed recommendation result separating verified eligible offers/alternatives
 * from retryable eligibility lookup failures without disclosing any hidden candidate SKU, name,
 * count, or rank.
 */
public record ScopedRecommendationResult(
        ScopedEligibilityDecision.LookupStatus eligibilityLookupStatus,
        String eligibilityRevision,
        int totalEligibleCount,
        List<RecommendedProductDto> recommendations,
        List<RecommendedProductDto> alternatives,
        String retryMessage) {

    public ScopedRecommendationResult {
        recommendations = recommendations == null ? List.of() : List.copyOf(recommendations);
        alternatives = alternatives == null ? List.of() : List.copyOf(alternatives);
    }

    public static ScopedRecommendationResult retryableUnavailable(String retryMessage) {
        return new ScopedRecommendationResult(
                ScopedEligibilityDecision.LookupStatus.RETRYABLE_UNAVAILABLE,
                null,
                0,
                List.of(),
                List.of(),
                retryMessage == null || retryMessage.isBlank()
                        ? "Eligibility verification is temporarily unavailable; please retry"
                        : retryMessage);
    }

    public static ScopedRecommendationResult verified(
            String eligibilityRevision,
            List<RecommendedProductDto> rankedEligible) {
        List<RecommendedProductDto> items = rankedEligible == null ? List.of() : List.copyOf(rankedEligible);
        List<RecommendedProductDto> alternatives = items.size() > 1
                ? List.copyOf(items.subList(1, items.size()))
                : List.of();
        return new ScopedRecommendationResult(
                ScopedEligibilityDecision.LookupStatus.VERIFIED,
                eligibilityRevision,
                items.size(),
                items,
                alternatives,
                null);
    }
}
