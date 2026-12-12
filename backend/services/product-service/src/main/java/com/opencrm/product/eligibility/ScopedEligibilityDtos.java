package com.opencrm.product.eligibility;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Request and response DTOs for DRG-422 (A1.1..A1.2) scoped catalog eligibility rules and evaluation.
 */
public final class ScopedEligibilityDtos {

    private ScopedEligibilityDtos() {
    }

    public record CreateRuleRequest(
            Long productId,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            EligibilityVerdict verdict,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String reasonCode,
            Integer policyVersion) {
    }

    public record UpdateRuleRequest(
            EligibilityVerdict verdict,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String reasonCode,
            Boolean active) {
    }

    public record RuleResponse(
            Long id,
            String uuid,
            String tenantId,
            Long productId,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            EligibilityVerdict verdict,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String reasonCode,
            int policyVersion,
            boolean active) {
        public static RuleResponse from(ScopedEligibilityRule rule) {
            return new RuleResponse(
                    rule.getId(),
                    rule.getUuid(),
                    rule.getTenantId(),
                    rule.getProductId(),
                    rule.getAccountId(),
                    rule.getSegment(),
                    rule.getRegion(),
                    rule.getSellingChannel(),
                    rule.getIntent(),
                    rule.getReleaseVersion(),
                    rule.getVerdict(),
                    rule.getEffectiveFrom(),
                    rule.getEffectiveTo(),
                    rule.getReasonCode(),
                    rule.getPolicyVersion(),
                    rule.isActive());
        }
    }

    public record EvaluateEligibilityRequest(
            List<Long> productIds,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            LocalDate asOf,
            String tenantId) {
    }

    public record CandidateEligibilityResult(
            Long productId,
            EligibilityVerdict verdict,
            String reasonCode,
            String eligibilityRevision,
            Instant evaluatedAt,
            Long matchedRuleId,
            Integer matchedPolicyVersion) {
    }

    public record EvaluateEligibilityResponse(
            String tenantId,
            LocalDate asOf,
            Instant evaluatedAt,
            List<CandidateEligibilityResult> results) {
    }

    public record PriorEligibilityAssertion(
            Long productId,
            String eligibilityRevision) {
    }

    public record ReEvaluateEligibilityRequest(
            List<PriorEligibilityAssertion> priorAssertions,
            String accountId,
            String segment,
            String region,
            String sellingChannel,
            String intent,
            String releaseVersion,
            LocalDate asOf,
            String tenantId) {
    }

    public record ReEvaluatedCandidateResult(
            Long productId,
            EligibilityVerdict verdict,
            String reasonCode,
            boolean assignmentChanged,
            String priorEligibilityRevision,
            String currentEligibilityRevision,
            Instant evaluatedAt,
            Long matchedRuleId,
            Integer matchedPolicyVersion) {
    }

    public record ReEvaluateEligibilityResponse(
            String tenantId,
            LocalDate asOf,
            Instant evaluatedAt,
            List<ReEvaluatedCandidateResult> results) {
    }
}
