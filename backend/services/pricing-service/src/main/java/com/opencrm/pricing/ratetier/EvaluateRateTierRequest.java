package com.opencrm.pricing.ratetier;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request DTO to evaluate an estimated usage volume against either an explicit {@code scheduleUuid}
 * or the active schedule for {@code (productExternalId, metricCode, currencyCode, asOfDate)} within
 * the caller's verified JWT {@code tid} tenant (DRG-337).
 *
 * <p>Deliberately carries NO {@code tenantId} field: tenant identity is derived exclusively from the
 * verified JWT {@code tid} claim.</p>
 */
public record EvaluateRateTierRequest(
        @Size(max = 36) String scheduleUuid,
        @Size(max = 255) String productExternalId,
        @Size(max = 100) String metricCode,
        @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
        String currencyCode,
        LocalDate asOfDate,
        @NotNull BigDecimal estimatedQuantity) {
}
