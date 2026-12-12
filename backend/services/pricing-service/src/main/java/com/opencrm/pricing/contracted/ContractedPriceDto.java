package com.opencrm.pricing.contracted;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** A recorded contracted price. {@code id} is the record's public UUID. */
public record ContractedPriceDto(
        String id,
        String customerExternalId,
        String productExternalId,
        String currency,
        BigDecimal unitPrice,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate validFrom,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate validTo,
        String agreementReference,
        Instant recordedAt,
        ContractedPriceApplicationMode applicationMode,
        List<String> allowedAdjustments) {

    public ContractedPriceDto {
        allowedAdjustments = allowedAdjustments == null ? List.of() : List.copyOf(allowedAdjustments);
    }

    /** Backward-compatible 9-arg constructor preserving legacy callers/tests without explicit mode. */
    public ContractedPriceDto(
            String id,
            String customerExternalId,
            String productExternalId,
            String currency,
            BigDecimal unitPrice,
            LocalDate validFrom,
            LocalDate validTo,
            String agreementReference,
            Instant recordedAt) {
        this(id, customerExternalId, productExternalId, currency, unitPrice, validFrom, validTo,
                agreementReference, recordedAt, null, List.of());
    }
}
