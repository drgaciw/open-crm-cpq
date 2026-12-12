package com.opencrm.approval.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * The quote version {@code EvaluateQuote} compares with commercial policy. Percent fields are percentages
 * (25 means 25%), not fractions. A null measurement means the quote version does not carry that fact.
 */
public record QuoteVersionFacts(
        String quoteId,
        Long quoteVersion,
        String tenantId,
        String segment,
        String productFamily,
        String region,
        BigDecimal discountPercent,
        BigDecimal marginPercent,
        Integer termMonths,
        List<String> clauseCodes,
        LocalDate asOf,
        List<PeriodPolicyFacts> periods) {

    public QuoteVersionFacts {
        clauseCodes = clauseCodes == null ? List.of() : List.copyOf(clauseCodes);
        periods = periods == null ? List.of() : List.copyOf(periods);
    }

    /** Backward-compatible 11-argument constructor for quote-level evaluations without period breakdown. */
    public QuoteVersionFacts(
            String quoteId,
            Long quoteVersion,
            String tenantId,
            String segment,
            String productFamily,
            String region,
            BigDecimal discountPercent,
            BigDecimal marginPercent,
            Integer termMonths,
            List<String> clauseCodes,
            LocalDate asOf) {
        this(quoteId, quoteVersion, tenantId, segment, productFamily, region,
                discountPercent, marginPercent, termMonths, clauseCodes, asOf, List.of());
    }
}
