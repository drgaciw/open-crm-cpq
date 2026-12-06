package com.opencrm.document.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * The figures of one quote version as they are printed. Rendering formats them and never recalculates them.
 *
 * <p>The caller supplies this snapshot: document-generation has no accepted call edge to quote-service (ADR-017 D-01),
 * so the values are not verified. See docs/plans/drg-456-quote-snapshot-source-brief.md.
 */
public record QuoteVersionSnapshot(
        @NotBlank @Size(max = 100) String quoteNumber,
        @NotBlank @Size(max = 255) String customerName,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull LocalDate issueDate,
        LocalDate validUntil,
        @NotEmpty @Size(max = 500) List<@NotNull @Valid Line> lines,
        @NotNull @Digits(integer = 15, fraction = 6) BigDecimal total) {

    public record Line(
            @NotBlank @Size(max = 1000) String description,
            @NotNull @Digits(integer = 15, fraction = 6) BigDecimal quantity,
            @NotNull @Digits(integer = 15, fraction = 6) BigDecimal unitPrice,
            @NotNull @Digits(integer = 15, fraction = 6) BigDecimal amount) {
    }
}
