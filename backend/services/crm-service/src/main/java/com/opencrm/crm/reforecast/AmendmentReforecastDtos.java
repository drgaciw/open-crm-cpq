package com.opencrm.crm.reforecast;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * DRG-600 DTOs for default-off amendment CRM re-forecast preview and guarded trigger.
 *
 * <p>Audit-safe summary records carry only counts, deltas, currency, idempotency key, and
 * revision metadata (zero raw unit prices, discounts, or line-item pricing fields per OQ-600-8).
 */
public final class AmendmentReforecastDtos {

    private AmendmentReforecastDtos() {
    }

    /** Request payload for re-forecast preview or trigger. */
    public record ReforecastRequest(
            String dealId,
            UUID documentId,
            Integer revisionNo,
            Integer priorRevisionNo,
            String contentDigest,
            BigDecimal camArr,
            Integer termMonths,
            String amendmentCurrency,
            String dealCurrency,
            BigDecimal dealAmount,
            Boolean deriveArrFromDealAmount,
            Integer impactedLineCount
    ) {
    }

    /**
     * Audit-safe re-forecast projection summary (OQ-600-8): contains only aggregate counts,
     * ARR/TCV deltas, currency, deterministic SHA-256 idempotency key, and revision supersession flags.
     */
    public record AuditSafeReforecastSummary(
            String dealId,
            UUID documentId,
            int revisionNo,
            Integer priorRevisionNo,
            String idempotencyKey,
            String currencyCode,
            BigDecimal camArr,
            int termMonths,
            BigDecimal tcvDelta,
            int impactedLineCount,
            boolean supersedesPriorRevision,
            boolean staleRevisionIgnored
    ) {
    }

    /** Envelope returned by preview and trigger endpoints. */
    public record ReforecastResponse(
            boolean dryRun,
            boolean liveReforecastEnabled,
            boolean dealMutated,
            boolean amendmentEventsReserved,
            String recordedPrincipal,
            AuditSafeReforecastSummary summary
    ) {
    }
}
