package com.opencrm.pricing.renewal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

/**
 * DRG-539 / DRG-567 fail-closed client port for resolving as-of list prices from {@code pricebook-service}.
 *
 * <p>Implementations MUST return {@link Optional#empty()} on any miss, ambiguity, HTTP 4xx/5xx,
 * timeout, or transport failure — never inventing or caching stale list prices.</p>
 */
public interface PriceBookAsOfClient {

    Optional<ResolvedAsOfPrice> resolveAsOf(PriceBookAsOfQuery query);

    record PriceBookAsOfQuery(
            LocalDate effectiveDate,
            String productExternalId,
            String currency,
            String region,
            String unitOfMeasure,
            Long priceBookId
    ) {
    }

    record ResolvedAsOfPrice(
            BigDecimal listUnit,
            String versionId,
            LocalDate effectiveDate,
            String currency,
            String region,
            Long priceBookId,
            Boolean active
    ) {
        public ResolvedAsOfPrice(BigDecimal listUnit, String versionId, LocalDate effectiveDate) {
            this(listUnit, versionId, effectiveDate, null, null, null, null);
        }
    }
}
