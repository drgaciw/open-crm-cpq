package com.opencrm.pricing.optimization;

import com.opencrm.pricing.customer.CustomerSegment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Server-owned authoritative source of immutable, versioned commercial offers for DRG-440 / DRG-1023 advisory
 * comparisons. Callers cannot forge offer prices, versions, or eligibility booleans; the comparison service validates
 * each {@link CatalogOffer} independently against server customer segment, currency, effective window, and
 * deterministic pricing/policy hard limits.
 */
@FunctionalInterface
public interface EligibleOfferCatalog {

    List<CatalogOffer> findOffers(
            String customerExternalId,
            CustomerSegment segment,
            List<String> productExternalIds,
            String currency,
            LocalDate asOfDate);

    static EligibleOfferCatalog empty() {
        return (customerExternalId, segment, productExternalIds, currency, asOfDate) -> List.of();
    }

    /** Immutable, versioned canonical offer record owned by the server catalog. */
    record CatalogOffer(
            String offerId,
            String offerVersion,
            String productExternalId,
            String currency,
            BigDecimal canonicalUnitPrice,
            CustomerSegment requiredSegment,
            boolean active,
            boolean retired,
            LocalDate effectiveFrom,
            LocalDate effectiveTo) {

        public CatalogOffer {
            Objects.requireNonNull(offerId, "offerId");
            Objects.requireNonNull(offerVersion, "offerVersion");
            Objects.requireNonNull(productExternalId, "productExternalId");
            Objects.requireNonNull(currency, "currency");
            Objects.requireNonNull(canonicalUnitPrice, "canonicalUnitPrice");
        }
    }
}
