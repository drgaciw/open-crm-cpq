package com.opencrm.common.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.opencrm.common.exception.ResourceNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.LocalDate;
import java.util.List;

/** E1 service-only snapshot. There is no caller price, channel, pricing date or second list of qualifiers. */
public record PooledQuote(@NotBlank String tenantId, @NotBlank String quoteExternalId,
                          @NotBlank String customerExternalId, @NotBlank String region,
                          @Pattern(regexp = "[A-Z]{3}") @NotNull String currency,
                          @NotNull LocalDate termStartDate, @Positive int durationInMonths,
                          @NotBlank @Size(max = 128) @Pattern(regexp = KEY) String version,
                          String subscriptionType, String dealType,
                          @NotEmpty @Size(max = MAX_LINES) List<@NotNull @Valid Line> lines) {
    public static final int MAX_LINES = 500;
    public static final int MAX_QUANTITY = 1_000_000;
    public static final String KEY = "[A-Za-z0-9_.:/-]+";
    public static final String GROUP = "[\\p{L}\\p{N}_.:/ -]+";

    public record Line(@NotBlank @Size(max = 128) @Pattern(regexp = KEY) String lineId,
                       @NotBlank String productExternalId, @Positive @Max(MAX_QUANTITY) int quantity,
                       @NotBlank @Size(max = 50) @Pattern(regexp = GROUP) String billingUnit, String lineItemType,
                       @Size(max = 128) @Pattern(regexp = KEY) String bundleId,
                       @Size(max = 100) @Pattern(regexp = GROUP) String groupId,
                       @NotNull LocalDate start, @NotNull LocalDate endExclusive) {
        @JsonAnySetter
        void unknownField(String name, Object value) {
            throw new IllegalArgumentException("Unknown pool line field");
        }
    }

    @JsonAnySetter
    void unknownField(String name, Object value) {
        throw new IllegalArgumentException("Unknown pool field");
    }

    public static ResourceNotFoundException miss() {
        return new ResourceNotFoundException("Quote not found");
    }
}
