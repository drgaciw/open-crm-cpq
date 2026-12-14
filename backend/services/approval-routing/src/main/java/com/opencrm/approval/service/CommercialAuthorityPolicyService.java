package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.AuthorityComparisonSnapshot;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.DecisionTierComparator;
import com.opencrm.approval.domain.DecisionTierVocabulary;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PolicyExceptionGrant;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.QuotePolicyDecision;
import com.opencrm.approval.domain.QuotePolicyEvaluator;
import com.opencrm.approval.domain.QuoteVersionFacts;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * DRG-442..445 (A2.1..A2.3): keeps commercial authority strictly inside server-side policy rules
 * and approval matrix routing. Non-binding advisory signals (whether confident, disabled, absent,
 * or reversed) NEVER relax required approver tiers, parallel second-reviewer steps, or stale/drifted
 * policy re-evaluations.
 */
@Service
public class CommercialAuthorityPolicyService {

    public static final String STALE_EXCEPTION_EXPIRED = "STALE_EXCEPTION_EXPIRED";
    public static final String COMMERCIAL_INPUT_DRIFT = "COMMERCIAL_INPUT_DRIFT";
    public static final String ADVISORY_CANNOT_WAIVE_POLICY = "ADVISORY_CANNOT_WAIVE_POLICY";

    private static final List<QuoteApprovalTier> TIER_RANK = List.of(
            QuoteApprovalTier.DEAL_DESK,
            QuoteApprovalTier.SALES_VP,
            QuoteApprovalTier.CFO);

    /** Optional non-binding advisory signal; never alters binding route or policy verdict. */
    public record AdvisorySignal(
            String tier,
            DecisionTierVocabulary vocabulary,
            BigDecimal confidence,
            boolean enabled) {

        public static AdvisorySignal disabled() {
            return new AdvisorySignal(null, null, null, false);
        }

        public boolean present() {
            return enabled && tier != null && !tier.isBlank();
        }
    }

    /** Prior authorization context audited before recomputing on stale exception or commercial drift. */
    public record PriorAuthorizationContext(
            String quoteId,
            Long quoteVersion,
            String expectedCalculationDigest,
            BigDecimal expectedAmount,
            String priorDecisionId,
            List<PolicyExceptionGrant> priorExceptions) {

        public PriorAuthorizationContext {
            priorExceptions = priorExceptions == null ? List.of() : List.copyOf(priorExceptions);
        }
    }

    /** Outcome of A2.2 fail-closed stale-exception / drift recomputation with full retained audit evidence. */
    public record DriftRecomputationResult(
            boolean staleAuthorizationRejected,
            List<String> reasonCodes,
            QuotePolicyDecision recomputedDecision,
            String retainedPriorDecisionId,
            String retainedPriorDigest,
            List<PolicyExceptionGrant> retainedExpiredExceptions,
            boolean advisoryRetryIgnored) {

        public DriftRecomputationResult {
            reasonCodes = reasonCodes == null ? List.of() : List.copyOf(reasonCodes);
            retainedExpiredExceptions = retainedExpiredExceptions == null
                    ? List.of() : List.copyOf(retainedExpiredExceptions);
        }
    }

    /**
     * DRG-442..444 (A2.1 / A2.3): computes the immutable {@link AuthorityComparisonSnapshot} separating
     * advisory suggestion, minimum binding policy tier, actual approval route tiers (including parallel
     * second reviewer), and human disposition.
     *
     * <p>The returned {@code minimumPolicyTier}, {@code actualRouteTiers}, and
     * {@code requiresParallelSecondReviewer} are invariant with respect to {@code advisory}:
     * disabling, omitting, or reversing advice produces the exact same binding route.
     */
    public AuthorityComparisonSnapshot evaluateAuthority(
            QuotePolicyDecision policyDecision,
            ApprovalMatrixResolver.ResolvedRoute resolvedRoute,
            AdvisorySignal advisory,
            String humanDisposition) {
        Objects.requireNonNull(resolvedRoute, "resolvedRoute");
        List<QuoteApprovalTier> routeTiers = new ArrayList<>(resolvedRoute.requiredTiers());

        boolean policyRequiresSecond = policyDecision != null && policyDecision.requiresSecondApprover();
        boolean routeHasParallelPair = resolvedRoute.steps().stream()
                .anyMatch(step -> step.mode() == MatrixStepMode.PARALLEL && step.roles().size() >= 2);
        boolean routeHasMultipleSteps = resolvedRoute.steps().size() >= 2;
        boolean requiresParallelSecondReviewer = policyRequiresSecond || routeHasParallelPair || routeHasMultipleSteps;

        // If policy requires a second approver (e.g., DRG-1011 exception waiver) and the matrix only
        // named one role, append a distinct second reviewer tier without weakening the binding tier.
        if (policyRequiresSecond && routeTiers.size() < 2) {
            QuoteApprovalTier secondTier = selectDistinctSecondReviewer(routeTiers);
            if (!routeTiers.contains(secondTier)) {
                routeTiers.add(secondTier);
            }
        }

        QuoteApprovalTier minimumPolicyTier = highestTier(routeTiers);

        String advisoryTier = null;
        DecisionTierVocabulary advisoryVocabulary = null;
        BigDecimal advisoryConfidence = null;
        boolean advisoryAbsent = true;
        if (advisory != null && advisory.present()) {
            advisoryTier = DecisionTierVocabulary.normalize(advisory.tier());
            advisoryVocabulary = advisory.vocabulary();
            advisoryConfidence = advisory.confidence();
            advisoryAbsent = false;
        }

        DecisionTierComparator.ComparisonResult comparison = advisoryAbsent
                ? null
                : DecisionTierComparator.compare(
                        advisoryVocabulary,
                        advisoryTier,
                        DecisionTierVocabulary.QUOTE_APPROVAL,
                        minimumPolicyTier == null ? null : minimumPolicyTier.name());

        return new AuthorityComparisonSnapshot(
                advisoryTier,
                advisoryVocabulary,
                advisoryConfidence,
                advisoryAbsent,
                minimumPolicyTier,
                List.copyOf(routeTiers),
                requiresParallelSecondReviewer,
                humanDisposition == null || humanDisposition.isBlank() ? ApprovalStatus.PENDING.name() : humanDisposition.trim(),
                comparison);
    }

    /**
     * DRG-443 / DRG-1003 / DRG-1011: confirms whether an approval route is genuinely complete.
     * When {@code requiresParallelSecondReviewer} is true (or multiple route rows exist), a single
     * vote or duplicate approver NEVER completes the route.
     */
    public boolean isRouteComplete(List<ApprovalRequest> routeRows, boolean requiresParallelSecondReviewer) {
        if (routeRows == null || routeRows.isEmpty()) {
            return false;
        }
        boolean allApproved = routeRows.stream().allMatch(row -> row != null && row.getStatus() == ApprovalStatus.APPROVED);
        if (!allApproved) {
            return false;
        }
        if (requiresParallelSecondReviewer) {
            if (routeRows.size() < 2) {
                return false;
            }
            Set<String> distinctApprovers = new LinkedHashSet<>();
            for (ApprovalRequest row : routeRows) {
                if (row.getApproverId() != null && !row.getApproverId().isBlank()) {
                    distinctApprovers.add(row.getApproverId().trim());
                }
            }
            return distinctApprovers.size() >= 2;
        }
        return true;
    }

    /**
     * DRG-445 (A2.2): detects expired policy exceptions ({@code expiresAt <= asOf}) or quote amount /
     * {@code calculationDigest} drift after preview, fails closed on stale authorization, recomputes
     * the binding policy verdict from current server facts, retains prior decision & expired exception
     * evidence for audit, and ensures an advisory retry NEVER waives or authorizes the change.
     */
    public DriftRecomputationResult recomputeOnStaleOrDrift(
            PriorAuthorizationContext prior,
            QuoteVersionFacts currentFacts,
            String currentCalculationDigest,
            BigDecimal currentAmount,
            List<CommercialPolicy> activePolicies,
            Instant asOf,
            AdvisorySignal advisoryRetry) {
        Objects.requireNonNull(prior, "prior");
        Objects.requireNonNull(currentFacts, "currentFacts");
        Instant evaluationTime = asOf == null ? Instant.now() : asOf;

        List<PolicyExceptionGrant> expiredExceptions = prior.priorExceptions().stream()
                .filter(Objects::nonNull)
                .filter(grant -> grant.expiresAt() == null || !grant.expiresAt().isAfter(evaluationTime))
                .toList();

        boolean digestDrifted = prior.expectedCalculationDigest() != null
                && !prior.expectedCalculationDigest().equals(currentCalculationDigest);
        boolean amountDrifted = prior.expectedAmount() != null
                && currentAmount != null
                && prior.expectedAmount().compareTo(currentAmount) != 0;

        List<String> reasons = new ArrayList<>();
        if (!expiredExceptions.isEmpty()) {
            reasons.add(STALE_EXCEPTION_EXPIRED);
        }
        if (digestDrifted || amountDrifted) {
            reasons.add(COMMERCIAL_INPUT_DRIFT);
        }

        // Only grants still strictly in the future and matching current version/facts can be honored;
        // if commercial inputs drifted (new amount/digest), prior-version grants are NOT applied to waive drift.
        List<PolicyExceptionGrant> eligibleGrants = (digestDrifted || amountDrifted)
                ? List.of()
                : prior.priorExceptions();

        QuotePolicyDecision freshDecision = QuotePolicyEvaluator.evaluateQuote(
                currentFacts,
                activePolicies,
                eligibleGrants,
                evaluationTime);

        boolean advisoryRetryPresent = advisoryRetry != null && advisoryRetry.present();
        boolean staleRejected = !reasons.isEmpty();
        if (staleRejected && advisoryRetryPresent) {
            reasons.add(ADVISORY_CANNOT_WAIVE_POLICY);
        }

        return new DriftRecomputationResult(
                staleRejected,
                reasons,
                freshDecision,
                prior.priorDecisionId(),
                prior.expectedCalculationDigest(),
                expiredExceptions,
                advisoryRetryPresent);
    }

    private static QuoteApprovalTier highestTier(List<QuoteApprovalTier> tiers) {
        return tiers.stream()
                .filter(Objects::nonNull)
                .max(Comparator.comparingInt(TIER_RANK::indexOf))
                .orElse(null);
    }

    private static QuoteApprovalTier selectDistinctSecondReviewer(List<QuoteApprovalTier> existing) {
        if (existing.isEmpty()) {
            return QuoteApprovalTier.DEAL_DESK;
        }
        QuoteApprovalTier first = existing.getFirst();
        return switch (first) {
            case DEAL_DESK -> QuoteApprovalTier.SALES_VP;
            case SALES_VP -> QuoteApprovalTier.CFO;
            case CFO -> QuoteApprovalTier.SALES_VP;
        };
    }
}
