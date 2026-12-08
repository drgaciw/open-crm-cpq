package com.opencrm.pricebook.internal;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * DRG-539 response contract for {@code POST /internal/v1/price-books/resolve-as-of}.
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
        BigDecimal floorPrice
) {
}
