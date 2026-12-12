package com.opencrm.ai.ledger;

import java.util.Set;

/**
 * DRG-523 (A7.4): Data-use scope eligibility gate evaluated on EVERY provider route (including fallbacks)
 * before dispatching any prompt or evidence. Free-tier routes outside the approved data scope fail closed
 * with {@link #DATA_SCOPE_FALLBACK_FORBIDDEN}.
 */
public final class DataUseScopePolicy {

    public static final String DATA_SCOPE_FALLBACK_FORBIDDEN = "DATA_SCOPE_FALLBACK_FORBIDDEN";
    public static final String PUBLIC_APPROVED = "PUBLIC_APPROVED";

    private DataUseScopePolicy() {
    }

    public record RouteDataPolicy(
            String routeKey,
            String providerKind,
            boolean freeTier,
            Set<String> approvedDataScopes) {

        public RouteDataPolicy {
            approvedDataScopes = approvedDataScopes == null ? Set.of() : Set.copyOf(approvedDataScopes);
        }
    }

    public record EligibilityResult(boolean eligible, String denialReason) {
        public static EligibilityResult allowed() {
            return new EligibilityResult(true, null);
        }

        public static EligibilityResult forbidden(String reason) {
            return new EligibilityResult(false, reason);
        }
    }

    public static EligibilityResult checkEligibility(String requestedDataScope, RouteDataPolicy route) {
        if (requestedDataScope == null || requestedDataScope.isBlank() || route == null) {
            return EligibilityResult.forbidden(DATA_SCOPE_FALLBACK_FORBIDDEN);
        }
        String normalizedScope = requestedDataScope.strip();
        if (!route.approvedDataScopes().contains(normalizedScope)) {
            return EligibilityResult.forbidden(DATA_SCOPE_FALLBACK_FORBIDDEN);
        }
        if (route.freeTier() && !PUBLIC_APPROVED.equals(normalizedScope)) {
            return EligibilityResult.forbidden(DATA_SCOPE_FALLBACK_FORBIDDEN);
        }
        return EligibilityResult.allowed();
    }
}
