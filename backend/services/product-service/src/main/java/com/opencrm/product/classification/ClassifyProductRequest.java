package com.opencrm.product.classification;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.Locale;
import java.util.Set;

/**
 * DRG-493 / BC-15-01 ClassifyProduct. Format checks only: this does not check an ECCN or HS code against the
 * Commerce Control List or a tariff schedule.
 *
 * @param eccn            {@code EAR99}, or a CCL number such as {@code 5D002} with optional paragraphs
 *                        ({@code 5A992.c}, {@code 3A001.a.1})
 * @param hsCode          6 to 10 digits, no dots or spaces
 * @param countryOfOrigin ISO 3166-1 alpha-2, upper case
 */
public record ClassifyProductRequest(
        @NotBlank
        @Pattern(regexp = "EAR99|[0-9][A-E][0-9]{3}(\\.[a-z0-9]+)*", message = "must be EAR99 or an ECCN such as 5D002")
        String eccn,

        @NotBlank
        @Pattern(regexp = "[0-9]{6,10}", message = "must be 6 to 10 digits")
        String hsCode,

        @NotBlank
        @Pattern(regexp = "[A-Z]{2}", message = "must be an ISO 3166-1 alpha-2 code")
        String countryOfOrigin) {

    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    @JsonIgnore
    @AssertTrue(message = "countryOfOrigin must be an assigned ISO 3166-1 alpha-2 code")
    public boolean isCountryOfOriginAssigned() {
        return countryOfOrigin == null || ISO_COUNTRIES.contains(countryOfOrigin);
    }
}
