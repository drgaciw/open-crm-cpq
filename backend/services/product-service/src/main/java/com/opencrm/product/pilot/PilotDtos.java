package com.opencrm.product.pilot;

import java.time.LocalDate;
import java.util.List;

/**
 * DTOs for DRG-1067 (N5.1..N5.2) product proposal consolidation, completeness gating, controlled pilots,
 * expiry quote preservation, and independent scale promotion.
 */
public final class PilotDtos {

    private PilotDtos() {
    }

    public record ProposalIntakeRequest(
            String capabilityKey,
            String linkedSku,
            String customerProblem,
            String sourceReference,
            String ownerId,
            String targetSegment,
            String proposedCommercialModel,
            String successMetric,
            String baseline,
            LocalDate reviewDate,
            String stopCondition) {
    }

    public record ProposalDto(
            Long id,
            String capabilityKey,
            String linkedSku,
            String customerProblem,
            String ownerId,
            String targetSegment,
            String proposedCommercialModel,
            String successMetric,
            String baseline,
            LocalDate reviewDate,
            String stopCondition,
            ProposalDecision decision,
            List<String> sourceReferences,
            boolean sellableSkuCreated) {
    }

    public record PilotLaunchRequest(
            Long candidateProductId,
            List<String> requestedAccountIds,
            String segment,
            String region,
            String sellingChannel,
            String releaseVersion,
            LocalDate pilotStartDate,
            LocalDate pilotEndDate) {
    }

    public record PilotLaunchResultDto(
            Long proposalId,
            ProposalDecision decision,
            LocalDate pilotStartDate,
            LocalDate pilotEndDate,
            List<String> enrolledAccounts,
            List<String> rejectedAccounts) {
    }

    public record GuaranteedQuoteCheckRequest(
            String quoteId,
            String accountId,
            LocalDate asOf,
            LocalDate quotePriceGuaranteeEndDate) {
    }

    public record GuaranteedQuoteCheckResult(
            String quoteId,
            boolean newPilotStartsAllowed,
            boolean guaranteedQuotePreserved,
            boolean termsRewritten,
            boolean silentExtensionPerformed,
            String detail) {
    }

    public record ScaleDecisionRequest(
            String proposerId,
            String independentReviewerId,
            String releasePromotionId,
            String rationale) {
    }
}
