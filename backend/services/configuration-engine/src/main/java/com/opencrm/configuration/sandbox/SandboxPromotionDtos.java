package com.opencrm.configuration.sandbox;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-315 (BC-18-02, Catalog A8.1) immutable DTOs for pre-promotion sandbox configuration checks
 * and independent reviewer promotion approval.
 */
public final class SandboxPromotionDtos {

    private SandboxPromotionDtos() {
    }

    public enum RuleKind {
        REQUIRES,
        EXCLUDES
    }

    public record ComponentOptionRule(
            String ruleId,
            String sourceComponentPath,
            RuleKind kind,
            String targetComponentPath) {
    }

    public record OptionGroupSpec(
            String groupId,
            String componentPath,
            int minCardinality,
            int maxCardinality,
            List<String> availableOptionPaths,
            List<String> defaultSelectedPaths,
            boolean priceCovered,
            boolean fulfillmentMapped) {
    }

    public record RepresentativeScenario(
            String scenarioId,
            String offerCode,
            String description,
            List<String> selectedPaths) {
    }

    public record CandidatePackageRelease(
            String releaseId,
            String offerCode,
            String tenantId,
            List<String> referencedComponentPaths,
            Set<String> knownComponentPaths,
            List<OptionGroupSpec> optionGroups,
            List<ComponentOptionRule> rules,
            List<RepresentativeScenario> scenarios,
            String proposedBy) {
    }

    public record SandboxCheckFailure(
            String failureCode,
            String componentPath,
            List<String> conflictingRuleIds,
            String scenarioId,
            String message) {
    }

    public record ScenarioVerificationSummary(
            String scenarioId,
            String offerCode,
            boolean validConfigurationProduced,
            List<String> resolvedSelections,
            List<SandboxCheckFailure> failures) {
    }

    public record SandboxPromotionVerificationResult(
            UUID verificationId,
            String tenantId,
            String offerCode,
            String candidateReleaseId,
            String activeReleaseIdBefore,
            String activeReleaseIdAfter,
            boolean promotionAllowed,
            boolean activeReleasePreserved,
            List<SandboxCheckFailure> failures,
            List<ScenarioVerificationSummary> scenarioResults,
            Instant verifiedAt) {
    }

    public record PromotionApprovalRequest(
            String tenantId,
            String offerCode,
            String candidateReleaseId,
            UUID verificationId,
            String approverId,
            Set<String> approverAuthorities) {
    }

    public record PromotionDecisionRecord(
            UUID promotionId,
            String tenantId,
            String offerCode,
            String promotedReleaseId,
            String previousActiveReleaseId,
            String proposedBy,
            String approvedBy,
            Instant promotedAt) {
    }
}
