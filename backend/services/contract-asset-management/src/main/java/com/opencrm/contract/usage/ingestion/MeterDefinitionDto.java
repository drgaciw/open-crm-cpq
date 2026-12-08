package com.opencrm.contract.usage.ingestion;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO for a tenant-scoped capacity/usage meter definition (DRG-557).
 */
public record MeterDefinitionDto(
        UUID id,
        UUID tenantId,
        String metricCode,
        MeterCategory metricCategory,
        String displayName,
        String unitOfMeasure,
        int lateArrivalGraceHours,
        boolean active,
        String description,
        Instant createdAt,
        String createdBy) {
}
