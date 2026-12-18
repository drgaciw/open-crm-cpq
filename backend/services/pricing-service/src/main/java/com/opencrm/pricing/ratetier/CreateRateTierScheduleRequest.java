package com.opencrm.pricing.ratetier;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * Request DTO to create an immutable, tenant-scoped usage rate-tier schedule (DRG-337).
 *
 * <p>Deliberately carries NO {@code tenantId} field: tenant identity is derived exclusively from the
 * verified JWT {@code tid} claim.</p>
 */
public record CreateRateTierScheduleRequest(
        @NotBlank @Size(max = 255) String productExternalId,
        @NotBlank @Size(max = 100) String metricCode,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "currencyCode must be three upper-case letters")
        String currencyCode,
        @NotNull RateTierModel tierModel,
        @Size(max = 64) String unitOfMeasure,
        @NotNull LocalDate validFrom,
        LocalDate validTo,
        @Min(1) Integer scheduleVersion,
        @Size(max = 500) String description,
        @NotEmpty List<@NotNull @Valid RateTierDto> tiers,
        @Size(max = 16) String roundingPolicyVersion) {

    /** Backward-compatible 10-argument constructor defaulting {@code roundingPolicyVersion} to signed {@code v1}. */
    public CreateRateTierScheduleRequest(
            String productExternalId,
            String metricCode,
            String currencyCode,
            RateTierModel tierModel,
            String unitOfMeasure,
            LocalDate validFrom,
            LocalDate validTo,
            Integer scheduleVersion,
            String description,
            List<RateTierDto> tiers) {
        this(productExternalId, metricCode, currencyCode, tierModel, unitOfMeasure,
                validFrom, validTo, scheduleVersion, description, tiers, null);
    }
}
