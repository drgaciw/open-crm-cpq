package com.opencrm.pricing.contracted;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * RecordContractedPrice (DRG-436 / BC-03-06): the negotiated unit price of one SKU for one account over an inclusive
 * validity window. Dates are ISO {@code yyyy-MM-dd}; a null {@code validTo}
 * leaves the window open.
 */
public record RecordContractedPriceRequest(
        @NotBlank @Size(max = 255) String customerExternalId,
        @NotBlank @Size(max = 255) String productExternalId,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull @DecimalMin("0") @Digits(integer = 13, fraction = 6) BigDecimal unitPrice,
        @NotNull LocalDate validFrom,
        LocalDate validTo,
        @Size(max = 255) String agreementReference) {

    /** A misspelled {@code validTo} must not silently record an open-ended price that cannot be taken back. */
    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown field " + name);
    }
}
