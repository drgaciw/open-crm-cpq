package com.opencrm.approval.amendment;

import java.math.BigDecimal;

/**
 * OQ17 inputs computed from the persisted quote and the commercial policy.
 * Nothing in this record is taken from the evaluate-and-submit body.
 */
public record AmendmentQuoteFacts(
        String tenantId,
        String currency,
        String quoteVersion,
        boolean overrideTriggered,
        boolean backdatingTriggered,
        BigDecimal arrDelta,
        boolean arrDeltaUnknown,
        BigDecimal financeThresholdAmount,
        String accountId
) {
    public AmendmentQuoteFacts(
            String tenantId,
            String currency,
            String quoteVersion,
            boolean overrideTriggered,
            boolean backdatingTriggered,
            BigDecimal arrDelta,
            boolean arrDeltaUnknown,
            BigDecimal financeThresholdAmount) {
        this(tenantId, currency, quoteVersion, overrideTriggered, backdatingTriggered,
                arrDelta, arrDeltaUnknown, financeThresholdAmount, null);
    }
}
