package com.opencrm.product.adoption;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * DTOs for DRG-1068 (N6.1..N6.2) adoption funnel replay/late-arrival measurement and deduplicated
 * retirement human-review proposals.
 */
public final class AdoptionDtos {

    private AdoptionDtos() {
    }

    public enum AdoptionStage {
        START,
        CONFIGURE,
        QUOTE,
        ACCEPT,
        ACTIVATE
    }

    public enum ProposalAction {
        FIX,
        PROMOTE,
        MIGRATE,
        SUNSET
    }

    public record AdoptionEvent(
            String eventId,
            String sessionKey,
            AdoptionStage stage,
            String cohortKey,
            Instant occurredAt,
            Instant receivedAt,
            String missingDataCategory) {
    }

    public record AdoptionFunnelRequest(
            String releaseId,
            String offerSku,
            List<AdoptionEvent> events) {
    }

    public record AdoptionFunnelResultDto(
            String releaseId,
            String offerSku,
            int uniqueStarts,
            int uniqueConfigurations,
            int uniqueQuotes,
            int uniqueAccepts,
            int uniqueActivations,
            BigDecimal quoteToAcceptPercent,
            BigDecimal acceptToActivatePercent,
            Map<String, Integer> cohortCounts,
            long maxLateArrivalLagSeconds,
            int missingDataCategoryCount,
            Map<String, Integer> missingDataByCategory) {
    }

    public record RenewalContractImpact(
            String contractId,
            String accountId,
            LocalDate renewalDate,
            BigDecimal annualValue,
            String currency,
            boolean mappingContested,
            String holdReasonCode,
            boolean renewalPermitted) {
    }

    public record RetirementProposalRequest(
            String releaseId,
            String offerSku,
            ProposalAction proposalAction,
            BigDecimal observedAdoptionPercent,
            BigDecimal targetAdoptionPercent,
            List<String> eligibleSuccessors,
            List<RenewalContractImpact> upcomingRenewals) {
    }

    public record RetirementProposalResultDto(
            Long proposalId,
            String dedupKey,
            boolean idempotentReplay,
            ProposalAction proposalAction,
            List<RenewalContractImpact> orderedRenewals,
            List<RenewalContractImpact> contestedMappingHolds,
            List<String> eligibleSuccessors,
            boolean existingAgreementsPreserved,
            int migrationJobsCreated,
            boolean productLifecycleMutated) {
    }
}
