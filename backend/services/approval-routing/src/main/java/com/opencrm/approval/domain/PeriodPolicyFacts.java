package com.opencrm.approval.domain;

import java.math.BigDecimal;
import java.util.List;

/**
 * DRG-1025 (A8): Per-period commercial measurements evaluated independently by {@link QuotePolicyEvaluator}
 * so a high-margin period cannot average away or hide a failing period on a multi-period ramp quote.
 */
public record PeriodPolicyFacts(
        String periodId,
        BigDecimal discountPercent,
        BigDecimal marginPercent,
        Integer termMonths,
        List<String> clauseCodes,
        BigDecimal absoluteFloorPrice,
        BigDecimal netUnitPrice,
        BigDecimal amount) {

    public PeriodPolicyFacts {
        clauseCodes = clauseCodes == null ? List.of() : List.copyOf(clauseCodes);
    }
}
