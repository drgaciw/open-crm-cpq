package com.opencrm.pricing.ratetier;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Response DTO for a persisted tenant-scoped {@link RateTierSchedule} (DRG-337).
 */
public record RateTierScheduleDto(
        String uuid,
        String tenantId,
        String productExternalId,
        String metricCode,
        String currencyCode,
        RateTierModel tierModel,
        String unitOfMeasure,
        LocalDate validFrom,
        LocalDate validTo,
        int scheduleVersion,
        String description,
        List<RateTierDto> tiers,
        Instant createdAt) {
}
