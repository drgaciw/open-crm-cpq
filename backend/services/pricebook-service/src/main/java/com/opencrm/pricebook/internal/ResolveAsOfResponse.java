package com.opencrm.pricebook.internal;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-539 / DRG-1020 response contract for {@code POST /internal/v1/price-books/resolve-as-of}.
 */
public record ResolveAsOfResponse(
        Long priceBookId,
        String priceBookVersionId,
        Long entryId,
        String productExternalId,
        String currency,
        String unitOfMeasure,
        LocalDate effectiveDate,
        BigDecimal listPrice,
        BigDecimal floorPrice,
        String region,
        String status
) {
    public ResolveAsOfResponse(
            Long priceBookId,
            String priceBookVersionId,
            Long entryId,
            String productExternalId,
            String currency,
            String unitOfMeasure,
            LocalDate effectiveDate,
            BigDecimal listPrice,
            BigDecimal floorPrice) {
        this(priceBookId, priceBookVersionId, entryId, productExternalId, currency, unitOfMeasure,
                effectiveDate, listPrice, floorPrice, null, null);
    }
}
