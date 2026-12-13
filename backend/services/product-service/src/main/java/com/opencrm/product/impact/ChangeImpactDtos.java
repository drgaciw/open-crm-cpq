package com.opencrm.product.impact;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DTOs for DRG-1063 (N1.1..N1.2, A8.1..A8.3) product change-impact preview, launch readiness gating,
 * adoption funnel deduplication, and PDF excerpt discrepancy tracking.
 */
public final class ChangeImpactDtos {

    private ChangeImpactDtos() {
    }

    public record AffectedParentPath(
            List<String> pathSkus,
            String bundleName) {
    }

    public record InstalledSubscriptionExposure(
            String subscriptionId,
            String accountId,
            String currency,
            BigDecimal annualAmount,
            String effectiveWindow,
            String owner,
            List<String> matchedPathSkus) {
    }

    public record PipelineOfferExposure(
            String offerId,
            String kind,
            String currency,
            BigDecimal amount,
            String effectiveWindow,
            String owner) {
    }

    public record SourceFreshness(
            String sourceId,
            boolean available,
            Instant lastGoodAt,
            String unavailableReason) {
    }

    public record ChangeImpactPreviewRequest(
            String targetSku,
            String activeRelease,
            String candidateRelease,
            String changeKind,
            List<AffectedParentPath> parentPaths,
            List<String> dependentRulesAndBooks,
            List<InstalledSubscriptionExposure> installedSubscriptions,
            List<PipelineOfferExposure> pipelineOffers,
            List<SourceFreshness> dataSources,
            boolean retirementAction,
            String callerRole) {
    }

    public record CurrencyExposureGroup(
            String currency,
            String effectiveWindow,
            BigDecimal recurringRevenueTotal,
            int distinctSubscriptionCount,
            BigDecimal pipelineTotal,
            int openDraftCount,
            int guaranteedProposalCount,
            String owner,
            String remediation) {
    }

    public record OfferImpactItem(
            String offerId,
            String kind,
            String status,
            String currency,
            BigDecimal amount,
            String owner) {
    }

    public record ChangeImpactPreviewDto(
            String targetSku,
            String activeRelease,
            String candidateRelease,
            String changeKind,
            List<AffectedParentPath> parentPaths,
            List<String> dependentRulesAndBooks,
            boolean exposureKnown,
            boolean coverageComplete,
            Integer distinctSubscriptionCount,
            Map<String, BigDecimal> recurringRevenueByCurrency,
            Map<String, BigDecimal> pipelineExposureByCurrency,
            List<CurrencyExposureGroup> exposureGroups,
            List<OfferImpactItem> pipelineItems,
            List<SourceFreshness> unavailableSources,
            boolean retirementBlocked,
            boolean liveRecordsMutated,
            String blockReason) {
    }

    public record DocumentExcerptClaim(
            String sourceReference,
            String excerptText,
            String claimedCurrency,
            boolean approvedDocument) {
    }

    public record ReleaseScopeGateInput(
            String releaseId,
            String marketScope,
            String requiredLocale,
            String requiredCurrency,
            Set<String> availableLocales,
            Set<String> effectivePriceBookCurrencies,
            String contentOwner,
            String pricingOwner,
            List<DocumentExcerptClaim> documentExcerpts) {
    }

    public record ReleaseBlocker(
            String blockerCode,
            String marketScope,
            String responsibleOwner,
            String detail) {
    }

    public record DiscrepancyRecordDto(
            String releaseId,
            String marketScope,
            String sourceReference,
            String productOwner,
            String discrepancyCode,
            String detail,
            boolean priceBookCreated,
            boolean approvalSatisfied) {
    }

    public record LaunchReadinessRequest(
            String releaseId,
            int proposalRankScore,
            String productOwner,
            List<ReleaseScopeGateInput> scopes) {
    }

    public record LaunchReadinessResultDto(
            String releaseId,
            List<String> evaluatedScopes,
            boolean canProceed,
            boolean combinedReleaseBlocked,
            List<ReleaseBlocker> blockers,
            List<DiscrepancyRecordDto> discrepancies,
            int proposalRankScore,
            boolean mandatoryChecksPassed) {
    }

    public enum FunnelStage {
        START,
        CONFIGURE,
        QUOTE,
        ACCEPT,
        ACTIVATE
    }

    public record FunnelEvent(
            String eventId,
            String actorOrDealKey,
            FunnelStage stage,
            Instant occurredAt,
            boolean lateArrival) {
    }

    public record FunnelEvaluationRequest(
            String releaseId,
            List<FunnelEvent> events,
            List<String> missingDataSources) {
    }

    public record ReviewProposalDto(
            String proposalKey,
            String releaseId,
            String summary,
            boolean autoRolloutEnabled,
            boolean autoSunsetEnabled) {
    }

    public record FunnelAdoptionResultDto(
            String releaseId,
            int uniqueStarts,
            int uniqueConfigurations,
            int uniqueQuotes,
            int uniqueAccepts,
            int uniqueActivations,
            int duplicateEventsIgnored,
            BigDecimal quoteToAcceptPercent,
            BigDecimal acceptToActivatePercent,
            boolean hasLateData,
            List<String> missingDataIndicators,
            List<ReviewProposalDto> proposals,
            boolean automaticRolloutTriggered,
            boolean automaticSunsetTriggered) {
    }
}
