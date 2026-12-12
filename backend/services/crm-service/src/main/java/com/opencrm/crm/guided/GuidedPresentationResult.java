package com.opencrm.crm.guided;

import com.opencrm.crm.recommendation.ScopedEligibilityDecision;

import java.util.List;

/**
 * DRG-487 (A1.1): result of filtering guided selling offers through scoped fail-closed eligibility
 * BEFORE presentation. Returns retryable unavailable with zero offers when eligibility lookup fails.
 */
public record GuidedPresentationResult(
        ScopedEligibilityDecision.LookupStatus eligibilityLookupStatus,
        String eligibilityRevision,
        List<GuidedOfferOption> eligibleOffers,
        String retryMessage) {

    public GuidedPresentationResult {
        eligibleOffers = eligibleOffers == null ? List.of() : List.copyOf(eligibleOffers);
    }

    public static GuidedPresentationResult retryableUnavailable(String retryMessage) {
        return new GuidedPresentationResult(
                ScopedEligibilityDecision.LookupStatus.RETRYABLE_UNAVAILABLE,
                null,
                List.of(),
                retryMessage == null || retryMessage.isBlank()
                        ? "Eligibility verification is temporarily unavailable; please retry"
                        : retryMessage);
    }

    public static GuidedPresentationResult verified(
            String eligibilityRevision,
            List<GuidedOfferOption> eligibleOffers) {
        return new GuidedPresentationResult(
                ScopedEligibilityDecision.LookupStatus.VERIFIED,
                eligibilityRevision,
                eligibleOffers,
                null);
    }
}
