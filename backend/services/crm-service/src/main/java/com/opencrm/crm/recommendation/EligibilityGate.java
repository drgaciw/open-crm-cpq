package com.opencrm.crm.recommendation;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * BC-01 eligibility port for advisory product suggestions and guided selling.
 *
 * <p>{@link FailClosedEligibilityGate} is the default bean: with no {@link CatalogEligibilityClient}
 * or on omitted/failing lookups it excludes unverified candidates fail-closed.
 */
public interface EligibilityGate {

    /**
     * @param subject deal facts; never a mutable deal
     * @param candidateProductIds ids to check before ranking or presentation
     * @return ids among {@code candidateProductIds} that are ineligible or unverified
     */
    Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> candidateProductIds);

    /**
     * DRG-488 / DRG-487 (A1.1, A1.2): scoped eligibility evaluation returning explicit per-candidate
     * decisions and retryable lookup status. Defaults fail-closed when wrapping legacy implementations.
     */
    default ScopedEligibilityDecision.ScopedEligibilityResult evaluate(
            RecommendationSubject subject,
            ScopedEligibilityDecision.EligibilityScope scope,
            Collection<String> candidateProductIds) {
        if (candidateProductIds == null || candidateProductIds.isEmpty()) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.verified(null, Map.of());
        }
        try {
            Set<String> ineligible = ineligibleProductIds(subject, candidateProductIds);
            if (ineligible == null) {
                return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                        "Eligibility verification returned an incomplete result; please retry");
            }
            Map<String, ScopedEligibilityDecision.CandidateDecision> decisions = new LinkedHashMap<>();
            for (String id : candidateProductIds) {
                if (id == null || id.isBlank()) {
                    continue;
                }
                boolean rejected = ineligible.contains(id);
                decisions.put(id, new ScopedEligibilityDecision.CandidateDecision(
                        id,
                        rejected ? ScopedEligibilityDecision.Status.INELIGIBLE : ScopedEligibilityDecision.Status.ELIGIBLE,
                        rejected ? FailClosedEligibilityGate.OFFER_NOT_ELIGIBLE : null,
                        null));
            }
            return ScopedEligibilityDecision.ScopedEligibilityResult.verified(null, decisions);
        } catch (RuntimeException ex) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility verification is temporarily unavailable; please retry");
        }
    }
}
