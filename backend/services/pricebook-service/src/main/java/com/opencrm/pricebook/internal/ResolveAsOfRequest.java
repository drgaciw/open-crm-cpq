package com.opencrm.pricebook.internal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * DRG-539 request contract for {@code POST /internal/v1/price-books/resolve-as-of}.
 *
 * <p>Requires an explicit {@code effectiveDate}, {@code productExternalId}, and {@code currency}.
 * When {@code region} is supplied, resolution matches that exact region with zero fallthrough to
 * the default price book.</p>
 */
public record ResolveAsOfRequest(
        @NotNull LocalDate effectiveDate,
        @NotBlank String productExternalId,
        @NotBlank String currency,
        String region,
        String unitOfMeasure,
        Long priceBookId
) {
}
