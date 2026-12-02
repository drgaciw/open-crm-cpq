package com.opencrm.pricing.contracted;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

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
        Instant recordedAt) {
}
