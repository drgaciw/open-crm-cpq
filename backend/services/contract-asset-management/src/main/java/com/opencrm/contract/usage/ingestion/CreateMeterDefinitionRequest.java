package com.opencrm.contract.usage.ingestion;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request DTO to create a tenant-scoped capacity/usage meter definition (DRG-557).
 *
 * <p>Carries NO {@code tenantId} field: tenant identity comes exclusively from the verified JWT {@code tid}.</p>
 */
public record CreateMeterDefinitionRequest(
        @NotBlank @Size(max = 100) String metricCode,
        @NotNull MeterCategory metricCategory,
        @NotBlank @Size(max = 200) String displayName,
        @NotBlank @Size(max = 64) String unitOfMeasure,
        @Min(0) Integer lateArrivalGraceHours,
        Boolean active,
        @Size(max = 500) String description) {
}
