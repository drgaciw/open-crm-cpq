package com.opencrm.pricing.lines;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.opencrm.common.pricing.RampStep;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;
import java.util.List;

/**
 * PriceLines(configHash, context). Account, currency, quantity, term and date are all required. There is no
 * client-supplied price: list prices are resolved by the server.
 */
public record PriceLinesRequest(
        @NotNull @Pattern(regexp = "[0-9a-f]{64}") String configurationHash,
        @NotBlank String customerExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @Positive Integer durationInMonths,
        @NotNull @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate pricingDate,
        String quoteExternalId,
        String region,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate termStartDate,
        String subscriptionType,
        @NotEmpty List<@NotNull @Valid Line> lines) {

    public record Line(
            @NotBlank String productExternalId,
            @NotNull @Positive Integer quantity,
            String lineItemType,
            String billingFrequency,
            List<RampStep> schedule) {
    }
}
