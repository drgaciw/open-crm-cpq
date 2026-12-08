package com.opencrm.contract.usage.ingestion;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Request DTO for idempotent usage record ingestion (DRG-470 / BC-09-02).
 *
 * <p>Carries NO {@code tenantId} field: tenant identity comes exclusively from the verified JWT {@code tid}.</p>
 */
public record IngestUsageRequest(
        @NotBlank @Size(max = 200) String idempotencyKey,
        @NotBlank @Size(max = 128) String subscriptionId,
        @Size(max = 128) String contractId,
        @NotBlank @Size(max = 100) String metricCode,
        @NotNull BigDecimal quantity,
        @Size(max = 64) String unitOfMeasure,
        @NotNull Instant windowStart,
        @NotNull Instant windowEnd,
        @NotBlank @Size(max = 128) String sourceSystem,
        @Size(max = 255) String sourceReference,
        Boolean lateArrival) {
}
