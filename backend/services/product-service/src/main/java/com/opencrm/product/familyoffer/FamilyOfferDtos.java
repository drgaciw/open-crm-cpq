package com.opencrm.product.familyoffer;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DTOs for DRG-1065 (N3.1..N3.2) 3-layer Product Family -> Sellable Variant -> Dated Channel Offer model.
 */
public final class FamilyOfferDtos {

    private FamilyOfferDtos() {
    }

    public record CreateFamilyRequest(
            String familyCode,
            String name,
            Map<String, String> commonSpecs,
            List<String> declaredAxes) {
    }

    public record ProductFamilyDto(
            Long id,
            String familyCode,
            String name,
            Map<String, String> commonSpecs,
            List<String> declaredAxes) {
    }

    public record CreateVariantRequest(
            Long familyId,
            String sku,
            String fulfillmentIdentity,
            String orderIdentifier,
            Map<String, String> axisValues) {
    }

    public record SellableVariantDto(
            Long id,
            Long familyId,
            String sku,
            String fulfillmentIdentity,
            String orderIdentifier,
            Map<String, String> axisValues,
            String axisSignature) {
    }

    public record CreateChannelOfferRequest(
            Long variantId,
            String offerCode,
            String channel,
            String market,
            String termCode,
            String assortment,
            Map<String, String> localizedContent,
            String priceBookRef,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            boolean requiresPartnerAuth,
            Set<String> authorizedPartnerAccounts) {
    }

    public record ChannelOfferDto(
            Long id,
            Long variantId,
            String sku,
            String fulfillmentIdentity,
            String orderIdentifier,
            String offerCode,
            int offerVersion,
            String channel,
            String market,
            String termCode,
            String assortment,
            Map<String, String> localizedContent,
            String priceBookRef,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            String status,
            boolean requiresPartnerAuth) {
    }

    public record WithdrawOfferRequest(LocalDate cutoffDate) {
    }

    public record ChannelOfferSearchRequest(
            String channel,
            String market,
            String accountId,
            LocalDate asOf) {
    }

    public record OfferSelectionRequest(
            Long offerId,
            String channel,
            String accountId,
            LocalDate asOf,
            boolean priorCommitment,
            Integer pinnedOfferVersion) {
    }

    public record OfferSelectionResultDto(
            boolean permitted,
            String errorCode,
            ChannelOfferDto offer,
            String fulfillmentIdentity,
            String orderIdentifier,
            String priceBookRef,
            int resolvedOfferVersion) {
    }

    public record LegacyProductMigrationRequest(
            Long legacyProductId,
            String sku,
            String name,
            String fulfillmentIdentity,
            String orderIdentifier,
            String defaultMarket,
            String defaultPriceBookRef,
            LocalDate effectiveFrom) {
    }

    public record LegacyMigrationResultDto(
            ProductFamilyDto family,
            SellableVariantDto variant,
            ChannelOfferDto defaultOffer,
            boolean idempotentReplay) {
    }
}
