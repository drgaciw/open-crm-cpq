package com.opencrm.pricing.ssp;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/** BC-11 supplies identities and release pins, never commercial prices. Revision zero is the original. */
public record SspRequest(
        @NotBlank String contractId,
        @NotNull @Min(0) Integer revision,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currencyCode,
        @NotNull @Valid Inputs inputs,
        @Valid Original original,
        @Pattern(regexp = "[0-9a-f]{64}") String expectedBasisId) {

    public record Inputs(@NotBlank String version, @NotNull LocalDate asOfDate,
                         @NotNull @Size(min = 1, max = 1000) List<@NotNull @Valid Obligation> obligations) {}

    public record Obligation(@NotBlank String obligationId, @NotBlank String productExternalId,
                             @NotBlank String unit, @Pattern(regexp = "(?s).*\\S.*") String segment) {}

    public record Original(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String basisId,
                           @NotNull @Valid Inputs inputs,
                           @Pattern(regexp = "[A-Z]{3}") String currencyCode) {
        public Original(String basisId, Inputs inputs) {
            this(basisId, inputs, null);
        }
    }
}
