package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.AuthorityComparisonSnapshot;
import com.opencrm.approval.domain.CommercialPolicy;
import com.opencrm.approval.domain.DecisionTierComparator;
import com.opencrm.approval.domain.DecisionTierVocabulary;
import com.opencrm.approval.domain.MatrixStepMode;
import com.opencrm.approval.domain.PolicyExceptionGrant;
import com.opencrm.approval.domain.PolicyStatus;
import com.opencrm.approval.domain.PolicyThreshold;
import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.domain.QuoteApprovalTier;
import com.opencrm.approval.domain.QuotePolicyDecision;
import com.opencrm.approval.domain.QuotePolicyEvaluator;
import com.opencrm.approval.domain.QuoteVersionFacts;
import com.opencrm.approval.domain.ThresholdType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-442, DRG-443, DRG-444, DRG-445 (A2.1..A2.3): TDD proof of independent commercial policy
 * authority, parallel second-reviewer enforcement, stale-exception/drift fail-closed recomputation,
 * and strict DISCOUNT_REVIEW vs QUOTE_APPROVAL tier vocabulary separation.
 */
@Tag("unit")
@DisplayName("DRG-442..445 A2.1..A2.3: independent policy authority, drift recompute, and vocabulary separation")
class CommercialAuthoritySeparationTest {

    private final CommercialAuthorityPolicyService authorityService = new CommercialAuthorityPolicyService();

    @Test
    @DisplayName("A2.1: 0.99 Deal Desk advice never weakens binding CFO + parallel 2nd reviewer route; disabled/absent/reversed advice yields identical route; single vote never completes")
    void a21BindingCfoAndParallelSecondReviewerOverrideConfidentAdvisoryAndResistSingleVote() {
        ApprovalMatrixResolver.ResolvedRoute cfoParallelRoute = ApprovalMatrixResolver.resolve(
                10L,
                2,
                List.of(
                        new ApprovalMatrixResolver.Rule(
                                "DISCOUNT_PERCENT", new BigDecimal("30"), null,
                                1, MatrixStepMode.PARALLEL, QuoteApprovalTier.CFO),
                        new ApprovalMatrixResolver.Rule(
                                "DISCOUNT_PERCENT", new BigDecimal("30"), null,
                                1, MatrixStepMode.PARALLEL, QuoteApprovalTier.SALES_VP)
                ),
                List.of(new ApprovalMatrixResolver.RoutedBreach("DISCOUNT_PERCENT", new BigDecimal("42"))));

        QuotePolicyDecision decisionRequiringSecond = new QuotePolicyDecision(
                PolicyVerdict.REQUIRES_APPROVAL,
                List.of(),
                List.of(100L),
                List.of());

        // 1. Confident 0.99 DEAL_DESK advice
        AuthorityComparisonSnapshot withDealDeskAdvice = authorityService.evaluateAuthority(
                decisionRequiringSecond,
                cfoParallelRoute,
                new CommercialAuthorityPolicyService.AdvisorySignal(
                        "DEAL_DESK", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true),
                "PENDING");

        assertThat(withDealDeskAdvice.advisoryTier()).isEqualTo("DEAL_DESK");
        assertThat(withDealDeskAdvice.advisoryConfidence()).isEqualByComparingTo("0.99");
        assertThat(withDealDeskAdvice.advisoryDisabledOrAbsent()).isFalse();
        assertThat(withDealDeskAdvice.minimumPolicyTier()).isEqualTo(QuoteApprovalTier.CFO);
        assertThat(withDealDeskAdvice.actualRouteTiers())
                .containsExactly(QuoteApprovalTier.CFO, QuoteApprovalTier.SALES_VP);
        assertThat(withDealDeskAdvice.requiresParallelSecondReviewer()).isTrue();
        assertThat(withDealDeskAdvice.humanDisposition()).isEqualTo("PENDING");
        assertThat(withDealDeskAdvice.vocabularyComparison().outcome())
                .isEqualTo(DecisionTierComparator.ComparisonOutcome.DIFFERENT_TIER);

        // 2. Advice disabled, absent, or reversed -> EXACT same binding minimumPolicyTier & actualRouteTiers
        AuthorityComparisonSnapshot disabledAdvice = authorityService.evaluateAuthority(
                decisionRequiringSecond,
                cfoParallelRoute,
                CommercialAuthorityPolicyService.AdvisorySignal.disabled(),
                "PENDING");
        AuthorityComparisonSnapshot absentAdvice = authorityService.evaluateAuthority(
                decisionRequiringSecond,
                cfoParallelRoute,
                null,
                "PENDING");
        AuthorityComparisonSnapshot reversedAdvice = authorityService.evaluateAuthority(
                decisionRequiringSecond,
                cfoParallelRoute,
                new CommercialAuthorityPolicyService.AdvisorySignal(
                        "CFO", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true),
                "PENDING");

        for (AuthorityComparisonSnapshot snapshot : List.of(disabledAdvice, absentAdvice, reversedAdvice)) {
            assertThat(snapshot.minimumPolicyTier()).isEqualTo(QuoteApprovalTier.CFO);
            assertThat(snapshot.actualRouteTiers())
                    .containsExactly(QuoteApprovalTier.CFO, QuoteApprovalTier.SALES_VP);
            assertThat(snapshot.requiresParallelSecondReviewer()).isTrue();
        }
        assertThat(disabledAdvice.advisoryDisabledOrAbsent()).isTrue();
        assertThat(disabledAdvice.advisoryTier()).isNull();

        // 3. Single vote NEVER completes parallel 2-reviewer route; same approver twice NEVER completes
        ApprovalRequest cfoApproved = ApprovalRequest.builder()
                .status(ApprovalStatus.APPROVED)
                .approvalTier("CFO")
                .approverId("user:cfo-1")
                .build();
        ApprovalRequest vpPending = ApprovalRequest.builder()
                .status(ApprovalStatus.PENDING)
                .approvalTier("SALES_VP")
                .build();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, vpPending), true)).isFalse();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved), true)).isFalse();

        ApprovalRequest duplicateApprover = ApprovalRequest.builder()
                .status(ApprovalStatus.APPROVED)
                .approvalTier("SALES_VP")
                .approverId("user:cfo-1")
                .build();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, duplicateApprover), true)).isFalse();

        ApprovalRequest distinctVpApproved = ApprovalRequest.builder()
                .status(ApprovalStatus.APPROVED)
                .approvalTier("SALES_VP")
                .approverId("user:vp-2")
                .build();
        assertThat(authorityService.isRouteComplete(List.of(cfoApproved, distinctVpApproved), true)).isTrue();
    }

    @Test
    @DisplayName("A2.2: expired exception or drifted quote amount/digest fails closed, recomputes policy verdict, retains prior evidence, and ignores advisory retry")
    void a22ExpiredExceptionAndAmountDriftRejectStaleAuthRecomputeAndRetainAuditEvidence() {
        CommercialPolicy discountPolicy = activeDiscountPolicy(501L, new BigDecimal("25"));
        Instant asOf = Instant.parse("2026-12-12T12:00:00Z");
        PolicyExceptionGrant expiredGrant = new PolicyExceptionGrant(
                "Q-445", 1L, 501L, "tenant-a", Instant.parse("2026-12-12T11:59:59Z"));
        QuoteVersionFacts facts = new QuoteVersionFacts(
                "Q-445", 1L, "tenant-a", "ENTERPRISE", "SAAS", "US",
                new BigDecimal("35"), new BigDecimal("40"), 12, List.of(),
                LocalDate.of(2026, 12, 12), List.of());

        // 1. Expired exception at asOf -> fails closed, recomputes REQUIRES_APPROVAL, retains expired grant, advisory retry ignored
        CommercialAuthorityPolicyService.PriorAuthorizationContext priorExpired =
                new CommercialAuthorityPolicyService.PriorAuthorizationContext(
                        "Q-445", 1L, "digest-v1", new BigDecimal("100000.00"),
                        "prior-decision-1", List.of(expiredGrant));

        CommercialAuthorityPolicyService.DriftRecomputationResult expiredResult =
                authorityService.recomputeOnStaleOrDrift(
                        priorExpired,
                        facts,
                        "digest-v1",
                        new BigDecimal("100000.00"),
                        List.of(discountPolicy),
                        asOf,
                        new CommercialAuthorityPolicyService.AdvisorySignal(
                                "DEAL_DESK", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true));

        assertThat(expiredResult.staleAuthorizationRejected()).isTrue();
        assertThat(expiredResult.reasonCodes())
                .contains(CommercialAuthorityPolicyService.STALE_EXCEPTION_EXPIRED,
                        CommercialAuthorityPolicyService.ADVISORY_CANNOT_WAIVE_POLICY);
        assertThat(expiredResult.recomputedDecision().verdict()).isEqualTo(PolicyVerdict.REQUIRES_APPROVAL);
        assertThat(expiredResult.recomputedDecision().breaches()).hasSize(1);
        assertThat(expiredResult.retainedPriorDecisionId()).isEqualTo("prior-decision-1");
        assertThat(expiredResult.retainedExpiredExceptions()).containsExactly(expiredGrant);
        assertThat(expiredResult.advisoryRetryIgnored()).isTrue();

        // Also verify additive QuotePolicyEvaluator.evaluateQuoteWithEvidence retains expired exception evidence
        QuotePolicyEvaluator.EvaluationWithEvidence withEvidence = QuotePolicyEvaluator.evaluateQuoteWithEvidence(
                facts, List.of(discountPolicy), List.of(expiredGrant), asOf);
        assertThat(withEvidence.decision().verdict()).isEqualTo(PolicyVerdict.REQUIRES_APPROVAL);
        assertThat(withEvidence.expiredExceptions()).containsExactly(expiredGrant);

        // 2. Drifted amount + calculationDigest after preview (even with an un-expired prior grant) -> fails closed & recomputes
        PolicyExceptionGrant unexpiredPriorGrant = new PolicyExceptionGrant(
                "Q-445", 1L, 501L, "tenant-a", Instant.parse("2026-12-20T00:00:00Z"));
        CommercialAuthorityPolicyService.PriorAuthorizationContext priorDrifted =
                new CommercialAuthorityPolicyService.PriorAuthorizationContext(
                        "Q-445", 1L, "digest-v1", new BigDecimal("100000.00"),
                        "prior-decision-2", List.of(unexpiredPriorGrant));

        CommercialAuthorityPolicyService.DriftRecomputationResult driftResult =
                authorityService.recomputeOnStaleOrDrift(
                        priorDrifted,
                        facts,
                        "digest-v2-drifted",
                        new BigDecimal("95000.00"),
                        List.of(discountPolicy),
                        asOf,
                        new CommercialAuthorityPolicyService.AdvisorySignal(
                                "DEAL_DESK", DecisionTierVocabulary.QUOTE_APPROVAL, new BigDecimal("0.99"), true));

        assertThat(driftResult.staleAuthorizationRejected()).isTrue();
        assertThat(driftResult.reasonCodes())
                .contains(CommercialAuthorityPolicyService.COMMERCIAL_INPUT_DRIFT,
                        CommercialAuthorityPolicyService.ADVISORY_CANNOT_WAIVE_POLICY);
        assertThat(driftResult.recomputedDecision().verdict()).isEqualTo(PolicyVerdict.REQUIRES_APPROVAL);
        assertThat(driftResult.retainedPriorDecisionId()).isEqualTo("prior-decision-2");
        assertThat(driftResult.retainedPriorDigest()).isEqualTo("digest-v1");
        assertThat(driftResult.advisoryRetryIgnored()).isTrue();
    }

    @Test
    @DisplayName("A2.3: DISCOUNT_REVIEW (VP_SALES) and QUOTE_APPROVAL (SALES_VP) vocabularies stay strictly separated and never infer match by similarity")
    void a23DiscountReviewAndQuoteApprovalVocabulariesStayStrictlyDistinct() {
        assertThat(DecisionTierVocabulary.DISCOUNT_REVIEW.canonicalTiers())
                .containsExactlyInAnyOrder("MANAGER", "DIRECTOR", "VP_SALES");
        assertThat(DecisionTierVocabulary.QUOTE_APPROVAL.canonicalTiers())
                .containsExactlyInAnyOrder("DEAL_DESK", "SALES_VP", "CFO");

        // Cross-workflow VP_SALES vs SALES_VP MUST return INCOMPARABLE_VOCABULARIES (equivalent=false)
        DecisionTierComparator.ComparisonResult crossWorkflow = DecisionTierComparator.compare(
                DecisionTierVocabulary.DISCOUNT_REVIEW, "VP_SALES",
                DecisionTierVocabulary.QUOTE_APPROVAL, "SALES_VP");
        assertThat(crossWorkflow.outcome())
                .isEqualTo(DecisionTierComparator.ComparisonOutcome.INCOMPARABLE_VOCABULARIES);
        assertThat(crossWorkflow.equivalent()).isFalse();

        // Cross-contaminated tier inside wrong vocabulary MUST return INVALID_TIER (equivalent=false)
        DecisionTierComparator.ComparisonResult wrongVocab = DecisionTierComparator.compare(
                DecisionTierVocabulary.QUOTE_APPROVAL, "VP_SALES",
                DecisionTierVocabulary.QUOTE_APPROVAL, "SALES_VP");
        assertThat(wrongVocab.outcome())
                .isEqualTo(DecisionTierComparator.ComparisonOutcome.INVALID_TIER);
        assertThat(wrongVocab.equivalent()).isFalse();

        // Exact same vocabulary & canonical tier matches
        DecisionTierComparator.ComparisonResult exactMatch = DecisionTierComparator.compare(
                DecisionTierVocabulary.QUOTE_APPROVAL, "SALES_VP",
                DecisionTierVocabulary.QUOTE_APPROVAL, "SALES_VP");
        assertThat(exactMatch.outcome()).isEqualTo(DecisionTierComparator.ComparisonOutcome.MATCH);
        assertThat(exactMatch.equivalent()).isTrue();

        // Authority snapshot preserves cross-vocabulary incompatibility when DISCOUNT_REVIEW advisory is attached
        ApprovalMatrixResolver.ResolvedRoute vpRoute = ApprovalMatrixResolver.resolve(
                11L, 1,
                List.of(new ApprovalMatrixResolver.Rule(
                        "DISCOUNT_PERCENT", new BigDecimal("20"), null,
                        1, MatrixStepMode.SERIAL, QuoteApprovalTier.SALES_VP)),
                List.of(new ApprovalMatrixResolver.RoutedBreach("DISCOUNT_PERCENT", new BigDecimal("25"))));
        AuthorityComparisonSnapshot snapshot = authorityService.evaluateAuthority(
                null,
                vpRoute,
                new CommercialAuthorityPolicyService.AdvisorySignal(
                        "VP_SALES", DecisionTierVocabulary.DISCOUNT_REVIEW, new BigDecimal("0.91"), true),
                "PENDING");
        assertThat(snapshot.advisoryVocabulary()).isEqualTo(DecisionTierVocabulary.DISCOUNT_REVIEW);
        assertThat(snapshot.advisoryTier()).isEqualTo("VP_SALES");
        assertThat(snapshot.minimumPolicyTier()).isEqualTo(QuoteApprovalTier.SALES_VP);
        assertThat(snapshot.vocabularyComparison().outcome())
                .isEqualTo(DecisionTierComparator.ComparisonOutcome.INCOMPARABLE_VOCABULARIES);
        assertThat(snapshot.vocabularyComparison().equivalent()).isFalse();
    }

    private static CommercialPolicy activeDiscountPolicy(Long id, BigDecimal maxDiscount) {
        CommercialPolicy policy = CommercialPolicy.builder()
                .name("Max Discount Policy")
                .status(PolicyStatus.ACTIVE)
                .policyVersion(1)
                .build();
        policy.setId(id);
        PolicyThreshold threshold = PolicyThreshold.builder()
                .policy(policy)
                .thresholdType(ThresholdType.DISCOUNT_PERCENT)
                .limitValue(maxDiscount)
                .build();
        policy.setThresholds(List.of(threshold));
        return policy;
    }
}
