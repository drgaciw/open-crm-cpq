package com.opencrm.crm.recommendation;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * DRG-488 / DRG-487 (A1.1, A1.2): fail-closed scoped eligibility contracts.
 *
 * <p>Only candidates explicitly verified as {@link Status#ELIGIBLE} may pass into ranking, counts,
 * alternatives, guided presentation, or direct entry. Absent, omitted, {@link Status#UNDETERMINED},
 * {@link Status#INELIGIBLE}, and {@link Status#LOOKUP_UNAVAILABLE} candidates are always excluded.
 */
public final class ScopedEligibilityDecision {

    private ScopedEligibilityDecision() {
    }

    public enum Status {
        ELIGIBLE,
        INELIGIBLE,
        UNDETERMINED,
        LOOKUP_UNAVAILABLE
    }

    public enum LookupStatus {
        VERIFIED,
        RETRYABLE_UNAVAILABLE
    }

    public record EligibilityScope(
            String accountId,
            String channel,
            String intent,
            String releaseVersion,
            String region) {

        public static EligibilityScope of(String accountId, String channel, String intent, String releaseVersion) {
            return new EligibilityScope(accountId, channel, intent, releaseVersion, null);
        }
    }

    public record CandidateDecision(
            String productId,
            Status status,
            String reasonCode,
            String eligibilityRevision) {

        public boolean isVerifiedEligible() {
            return status == Status.ELIGIBLE;
        }
    }

    public record ScopedEligibilityResult(
            LookupStatus eligibilityLookupStatus,
            String eligibilityRevision,
            Map<String, CandidateDecision> decisions,
            String retryMessage) {

        public ScopedEligibilityResult {
            decisions = decisions == null ? Map.of() : Map.copyOf(decisions);
        }

        public static ScopedEligibilityResult retryableUnavailable(String retryMessage) {
            return new ScopedEligibilityResult(
                    LookupStatus.RETRYABLE_UNAVAILABLE,
                    null,
                    Map.of(),
                    retryMessage == null || retryMessage.isBlank()
                            ? "Eligibility verification is temporarily unavailable; please retry"
                            : retryMessage);
        }

        public static ScopedEligibilityResult verified(
                String eligibilityRevision,
                Map<String, CandidateDecision> decisions) {
            return new ScopedEligibilityResult(
                    LookupStatus.VERIFIED,
                    eligibilityRevision,
                    decisions == null ? Map.of() : new LinkedHashMap<>(decisions),
                    null);
        }

        public boolean isLookupUnavailable() {
            return eligibilityLookupStatus == LookupStatus.RETRYABLE_UNAVAILABLE;
        }

        public boolean isVerifiedEligible(String productId) {
            if (isLookupUnavailable() || productId == null) {
                return false;
            }
            CandidateDecision decision = decisions.get(productId);
            return decision != null && decision.isVerifiedEligible();
        }

        public CandidateDecision decisionFor(String productId) {
            if (isLookupUnavailable()) {
                return new CandidateDecision(productId, Status.LOOKUP_UNAVAILABLE, "ELIGIBILITY_LOOKUP_UNAVAILABLE", null);
            }
            CandidateDecision decision = productId == null ? null : decisions.get(productId);
            if (decision == null) {
                return new CandidateDecision(productId, Status.UNDETERMINED, "ELIGIBILITY_OMITTED", eligibilityRevision);
            }
            return decision;
        }

        public Set<String> eligibleIds(Collection<String> candidateProductIds) {
            if (isLookupUnavailable() || candidateProductIds == null || candidateProductIds.isEmpty()) {
                return Set.of();
            }
            Set<String> eligible = new LinkedHashSet<>();
            for (String id : candidateProductIds) {
                if (id != null && isVerifiedEligible(id)) {
                    eligible.add(id);
                }
            }
            return Set.copyOf(eligible);
        }

        public Set<String> ineligibleOrUnverified(Collection<String> candidateProductIds) {
            if (candidateProductIds == null || candidateProductIds.isEmpty()) {
                return Set.of();
            }
            Set<String> excluded = new LinkedHashSet<>();
            for (String id : candidateProductIds) {
                if (id != null && !isVerifiedEligible(id)) {
                    excluded.add(id);
                }
            }
            return Set.copyOf(excluded);
        }
    }
}
