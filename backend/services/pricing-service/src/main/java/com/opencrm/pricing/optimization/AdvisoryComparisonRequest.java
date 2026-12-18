package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.opencrm.pricing.optimization.PriceOptimizationRequest.Line;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.LocalDate;
import java.util.List;

/**
 * Strictly validated commercial request for DRG-440 / DRG-1023 advisory price comparison.
 *
 * <p>No client-supplied net price, unit cost, approval state/tier, price guarantee, revision number, hard limits,
 * offer price, or eligibility flag is accepted: {@code @JsonAnySetter} rejects unknown or forged fields with
 * {@code 400 MALFORMED_REQUEST}. All deterministic pricing, policy limits, revision/guarantee state, cost basis,
 * guidance bands, and canonical candidate offers are resolved exclusively from server-known trusted state.
 */
public record AdvisoryComparisonRequest(
        @NotBlank @Size(max = 255) String customerExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive @JsonDeserialize(using = PriceOptimizationRequest.WholeNumber.class) Integer durationInMonths,
        @NotNull @JsonDeserialize(using = PriceOptimizationRequest.IsoDate.class) LocalDate pricingDate,
        String quoteExternalId,
        String region,
        String subscriptionType,
        @NotEmpty List<@NotNull @Valid Line> lines) {

    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown or forbidden field " + name);
    }
}
