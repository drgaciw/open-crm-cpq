package com.opencrm.crm.recommendation;

import java.util.Collection;
import java.util.Set;

/**
 * Optional catalog eligibility reader. No HTTP client bean is registered in this package: CRM does not
 * call product-service directly from here.
 *
 * <p>An in-process adapter may expose a bean implementing {@link #evaluateScoped} (preferred, explicit
 * per-candidate verdicts) or {@link #ineligibleProductIds}. {@link FailClosedEligibilityGate} defaults
 * to fail-closed when no bean is present, on lookup failures, or when a candidate is omitted.
 */
public interface CatalogEligibilityClient {

    Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> candidateProductIds);

    /**
     * DRG-488 / DRG-487 (A1.1, A1.2): explicit scoped per-candidate eligibility evaluation.
     * Returning {@code null} indicates a legacy deny-list-only implementation.
     */
    default ScopedEligibilityDecision.ScopedEligibilityResult evaluateScoped(
            RecommendationSubject subject,
            ScopedEligibilityDecision.EligibilityScope scope,
            Collection<String> candidateProductIds) {
        return null;
    }
}
