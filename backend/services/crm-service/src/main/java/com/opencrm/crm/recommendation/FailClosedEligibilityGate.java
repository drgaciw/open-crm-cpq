package com.opencrm.crm.recommendation;

import com.opencrm.common.exception.BusinessException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * DRG-488 / DRG-487 (A1.1): default fail-closed {@link EligibilityGate}.
 *
 * <p>Never fails open:
 * <ul>
 *   <li>When no {@link CatalogEligibilityClient} bean is configured, every candidate is treated as
 *       unverified ({@link ScopedEligibilityDecision.LookupStatus#RETRYABLE_UNAVAILABLE}) and excluded.</li>
 *   <li>When the catalog client throws, times out, or returns null, lookup fails closed with
 *       {@link ScopedEligibilityDecision.LookupStatus#RETRYABLE_UNAVAILABLE} without disclosing any
 *       hidden candidate SKU, name, count, or rank.</li>
 *   <li>When the catalog client omits a candidate's decision, that candidate defaults to
 *       {@link ScopedEligibilityDecision.Status#UNDETERMINED} and is excluded while independently verified
 *       {@link ScopedEligibilityDecision.Status#ELIGIBLE} alternatives remain preserved.</li>
 * </ul>
 */
@Component
@Primary
public class FailClosedEligibilityGate implements EligibilityGate {

    public static final String ELIGIBILITY_LOOKUP_UNAVAILABLE = "ELIGIBILITY_LOOKUP_UNAVAILABLE";
    public static final String OFFER_NOT_ELIGIBLE = "OFFER_NOT_ELIGIBLE";

    private final ObjectProvider<CatalogEligibilityClient> catalogClients;
    private final CatalogEligibilityClient directClient;

    @Autowired
    public FailClosedEligibilityGate(ObjectProvider<CatalogEligibilityClient> catalogClients) {
        this.catalogClients = catalogClients;
        this.directClient = null;
    }

    public FailClosedEligibilityGate(CatalogEligibilityClient directClient) {
        this.catalogClients = null;
        this.directClient = directClient;
    }

    @Override
    public Set<String> ineligibleProductIds(RecommendationSubject subject, Collection<String> candidateProductIds) {
        if (candidateProductIds == null || candidateProductIds.isEmpty()) {
            return Set.of();
        }
        ScopedEligibilityDecision.ScopedEligibilityResult evaluated = evaluate(subject, null, candidateProductIds);
        return evaluated.ineligibleOrUnverified(candidateProductIds);
    }

    @Override
    public ScopedEligibilityDecision.ScopedEligibilityResult evaluate(
            RecommendationSubject subject,
            ScopedEligibilityDecision.EligibilityScope scope,
            Collection<String> candidateProductIds) {
        if (candidateProductIds == null || candidateProductIds.isEmpty()) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.verified(null, Map.of());
        }
        Set<String> normalizedCandidates = new LinkedHashSet<>();
        for (String id : candidateProductIds) {
            if (id != null && !id.isBlank()) {
                normalizedCandidates.add(id.trim());
            }
        }
        if (normalizedCandidates.isEmpty()) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.verified(null, Map.of());
        }

        CatalogEligibilityClient client = resolveClient();
        if (client == null) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility verification service is not configured; retry once catalog eligibility is available");
        }

        try {
            ScopedEligibilityDecision.ScopedEligibilityResult scoped =
                    client.evaluateScoped(subject, scope, normalizedCandidates);
            if (scoped != null) {
                if (scoped.isLookupUnavailable()) {
                    return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(scoped.retryMessage());
                }
                Map<String, ScopedEligibilityDecision.CandidateDecision> normalizedDecisions = new LinkedHashMap<>();
                for (String candidate : normalizedCandidates) {
                    ScopedEligibilityDecision.CandidateDecision decision = scoped.decisions().get(candidate);
                    if (decision == null) {
                        normalizedDecisions.put(candidate, new ScopedEligibilityDecision.CandidateDecision(
                                candidate,
                                ScopedEligibilityDecision.Status.UNDETERMINED,
                                "ELIGIBILITY_OMITTED",
                                scoped.eligibilityRevision()));
                    } else if (decision.status() == ScopedEligibilityDecision.Status.LOOKUP_UNAVAILABLE) {
                        return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                                "Eligibility verification unavailable for requested scope; please retry");
                    } else {
                        normalizedDecisions.put(candidate, decision);
                    }
                }
                return ScopedEligibilityDecision.ScopedEligibilityResult.verified(
                        scoped.eligibilityRevision(), normalizedDecisions);
            }

            // Legacy CatalogEligibilityClient path (deny-list only): null return still fails closed.
            Set<String> ineligible = client.ineligibleProductIds(subject, normalizedCandidates);
            if (ineligible == null) {
                return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                        "Eligibility verification returned an incomplete result; please retry");
            }
            Map<String, ScopedEligibilityDecision.CandidateDecision> decisions = new LinkedHashMap<>();
            for (String candidate : normalizedCandidates) {
                boolean rejected = ineligible.contains(candidate);
                decisions.put(candidate, new ScopedEligibilityDecision.CandidateDecision(
                        candidate,
                        rejected ? ScopedEligibilityDecision.Status.INELIGIBLE : ScopedEligibilityDecision.Status.ELIGIBLE,
                        rejected ? OFFER_NOT_ELIGIBLE : null,
                        null));
            }
            return ScopedEligibilityDecision.ScopedEligibilityResult.verified(null, decisions);
        } catch (RuntimeException ex) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility verification is temporarily unavailable; please retry");
        }
    }

    /**
     * DRG-488 (A1.1): rejects direct entry of any restricted, omitted, or unverified SKU without
     * disclosing hidden catalog details.
     */
    public ScopedEligibilityDecision.CandidateDecision requireEligibleForDirectEntry(
            RecommendationSubject subject,
            ScopedEligibilityDecision.EligibilityScope scope,
            String productId) {
        if (productId == null || productId.isBlank()) {
            throw new BusinessException("Product identifier is required", HttpStatus.BAD_REQUEST, "PRODUCT_ID_REQUIRED");
        }
        String normalizedId = productId.trim();
        ScopedEligibilityDecision.ScopedEligibilityResult result = evaluate(subject, scope, Set.of(normalizedId));
        if (result.isLookupUnavailable()) {
            throw new BusinessException(
                    result.retryMessage(),
                    HttpStatus.SERVICE_UNAVAILABLE,
                    ELIGIBILITY_LOOKUP_UNAVAILABLE);
        }
        ScopedEligibilityDecision.CandidateDecision decision = result.decisionFor(normalizedId);
        if (!decision.isVerifiedEligible()) {
            throw new BusinessException(
                    "Selected offer is not eligible for this account and scope",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    OFFER_NOT_ELIGIBLE);
        }
        return decision;
    }

    private CatalogEligibilityClient resolveClient() {
        if (directClient != null) {
            return directClient;
        }
        return catalogClients == null ? null : catalogClients.getIfAvailable();
    }
}
