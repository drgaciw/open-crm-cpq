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
        Instant createdAt,
        String roundingPolicyVersion) {

    /** Backward-compatible 13-argument constructor defaulting {@code roundingPolicyVersion} to {@code v1}. */
    public RateTierScheduleDto(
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
        this(uuid, tenantId, productExternalId, metricCode, currencyCode, tierModel, unitOfMeasure,
                validFrom, validTo, scheduleVersion, description, tiers, createdAt,
                RateTierEvaluator.DEFAULT_ROUNDING_POLICY_VERSION);
    }
}
