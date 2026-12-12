package com.opencrm.quote.release;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Domain models for DRG-421 (Catalog A4: immutable commercial release promotion/rollback,
 * quote revision release binding, validity/price-guarantee preservation, and fail-closed pricing dependencies).
 */
public final class CommercialReleaseModels {

    private CommercialReleaseModels() {
    }

    public enum ReleaseStatus {
        DRAFT,
        PROMOTED,
        ACTIVE,
        RETIRED
    }

    public enum TransitionType {
        PUBLISH,
        PROMOTE,
        ROLLBACK
    }

    public record CommercialReleaseRecord(
            UUID id,
            String tenantId,
            String environment,
            String releaseKey,
            String catalogVersion,
            String bundleVersion,
            String schemaVersion,
            String ruleVersion,
            String priceBookVersion,
            ReleaseStatus status,
            String authorId,
            String approverId,
            BigDecimal listPriceMultiplier,
            String releaseDigestSha256,
            String idempotencyKey,
            Instant publishedAt,
            Instant activatedAt,
            Instant retiredAt) {
    }

    public record ReleaseTransitionRecord(
            UUID id,
            String tenantId,
            String environment,
            String releaseKey,
            String previousActiveReleaseKey,
            TransitionType transitionType,
            String actorId,
            String idempotencyKey,
            Instant createdAt) {
    }

    /**
     * Pricing dependency input supplied by Pricing Service. {@code descriptiveCatalogListPrice} is strictly
     * informational and MUST NEVER be used as a fallback binding price (A4.3).
     */
    public record PricingDependencySnapshot(
            String priceBookVersion,
            String productSku,
            boolean productPresentInPricing,
            String pricingCatalogUnit,
            String billingUnit,
            BigDecimal effectiveUnitPrice,
            BigDecimal descriptiveCatalogListPrice) {
    }

    public record QuoteRevisionReleaseBinding(
            UUID id,
            String tenantId,
            String quoteNumber,
            int revisionNumber,
            String environment,
            String releaseKey,
            String catalogVersion,
            String bundleVersion,
            String schemaVersion,
            String ruleVersion,
            String priceBookVersion,
            String calculationDigest,
            BigDecimal pinnedNetAmount,
            String currency,
            LocalDate quoteValidUntil,
            LocalDate priceGuaranteeEndsAt,
            boolean approvalRefreshRequired,
            Instant boundAt) {
    }

    /**
     * End-to-end commercial handoff snapshot proving configuration, pricing replay, order handoff,
     * and fulfillment retain the quote's pinned release and net amount (A4.2).
     */
    public record HandoffRetentionView(
            String quoteNumber,
            int revisionNumber,
            String pinnedReleaseKey,
            BigDecimal retainedNetAmount,
            String currency,
            String calculationDigest,
            String configurationReleaseKey,
            String pricingReplayReleaseKey,
            String orderHandoffReleaseKey,
            String fulfillmentReleaseKey) {
    }

    public record ReleaseRevisionDiff(
            String quoteNumber,
            int previousRevision,
            int newRevision,
            String previousReleaseKey,
            String newReleaseKey,
            BigDecimal previousNetAmount,
            BigDecimal newNetAmount,
            BigDecimal netDeltaAmount,
            boolean approvalRefreshRequired,
            String reason) {
    }

    public record PublishReleaseCommand(
            String environment,
            String releaseKey,
            String catalogVersion,
            String bundleVersion,
            String schemaVersion,
            String ruleVersion,
            String priceBookVersion,
            BigDecimal listPriceMultiplier,
            String idempotencyKey) {
    }

    public record TransitionReleaseCommand(
            String environment,
            String releaseKey,
            String idempotencyKey) {
    }

    public record BindQuoteReleaseCommand(
            String environment,
            String quoteNumber,
            int revisionNumber,
            String explicitReleaseKey,
            PricingDependencySnapshot pricingDependency,
            BigDecimal quantity,
            String currency,
            LocalDate quoteValidUntil,
            LocalDate priceGuaranteeEndsAt) {
    }
}
