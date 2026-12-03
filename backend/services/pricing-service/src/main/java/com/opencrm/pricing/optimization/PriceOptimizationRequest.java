package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * Asks for advice on flat lines (DRG-440 / BC-03-11). There is no client-supplied price, segment, cost or band: the
 * server resolves them. Unknown fields are rejected, so a ramp {@code schedule} is refused rather than priced flat.
 * Dates are ISO {@code yyyy-MM-dd}.
 */
public record PriceOptimizationRequest(
        @NotBlank @Size(max = 255) String customerExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive Integer durationInMonths,
        @NotNull LocalDate pricingDate,
        String quoteExternalId,
        String region,
        String subscriptionType,
        @NotEmpty List<@NotNull @Valid Line> lines) {

    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown field " + name);
    }

    public record Line(
            @NotBlank @Size(max = 255) String productExternalId,
            @NotNull @Positive Integer quantity,
            String lineItemType,
            String billingFrequency) {

        @JsonAnySetter
        void unknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown field " + name);
        }
    }
}
