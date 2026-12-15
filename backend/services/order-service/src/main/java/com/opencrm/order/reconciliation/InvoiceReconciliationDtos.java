package com.opencrm.order.reconciliation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Immutable DTOs and enums for DRG-1062 (Pricing N6 / BC-17-06) accepted-terms-to-invoice and credit reconciliation.
 */
public final class InvoiceReconciliationDtos {

    private InvoiceReconciliationDtos() {
    }

    public enum ReconciliationEventType {
        ACCEPTED_TERM,
        AMENDMENT,
        ORDER,
        INVOICE_LINE,
        CREDIT_MEMO,
        USAGE_RERATE,
        OFF_INVOICE_REBATE,
        TAX,
        FX_ADJUSTMENT,
        TIMING_ADJUSTMENT,
        RATE_ADJUSTMENT
    }

    public enum VarianceCategory {
        QUANTITY,
        USAGE,
        RATE,
        TIMING,
        FX,
        CREDITS,
        TAX,
        UNEXPLAINED
    }

    public enum ReconciliationStatus {
        RECONCILED,
        VARIANCE_OPEN,
        PENDING_UNTIL_DUE
    }

    public record ReconciliationEventInput(
            String eventId,
            String reconciliationKey,
            ReconciliationEventType eventType,
            VarianceCategory varianceCategory,
            BigDecimal amount,
            String currency,
            LocalDate serviceWindowStart,
            LocalDate serviceWindowEnd,
            LocalDate dueDate,
            String sourceReferenceId,
            BigDecimal expectedUsageAmount,
            Instant occurredAt
    ) {
    }

    public record StoredReconciliationEvent(
            UUID id,
            String tenantId,
            String reconciliationKey,
            String eventId,
            ReconciliationEventType eventType,
            VarianceCategory varianceCategory,
            BigDecimal amount,
            String currency,
            LocalDate serviceWindowStart,
            LocalDate serviceWindowEnd,
            LocalDate dueDate,
            String sourceReferenceId,
            BigDecimal expectedUsageAmount,
            Instant occurredAt,
            Instant recordedAt
    ) {
    }

    public record ServiceWindow(
            LocalDate startDate,
            LocalDate endDate
    ) {
    }

    public record EvidenceLinks(
            List<String> acceptedTermIds,
            List<String> amendmentIds,
            List<String> orderIds,
            List<String> invoiceLineIds,
            List<String> creditIds,
            List<String> rebateIds
    ) {
        public EvidenceLinks {
            acceptedTermIds = acceptedTermIds == null ? List.of() : List.copyOf(acceptedTermIds);
            amendmentIds = amendmentIds == null ? List.of() : List.copyOf(amendmentIds);
            orderIds = orderIds == null ? List.of() : List.copyOf(orderIds);
            invoiceLineIds = invoiceLineIds == null ? List.of() : List.copyOf(invoiceLineIds);
            creditIds = creditIds == null ? List.of() : List.copyOf(creditIds);
            rebateIds = rebateIds == null ? List.of() : List.copyOf(rebateIds);
        }
    }

    public record ReconciliationReport(
            String tenantId,
            String reconciliationKey,
            ReconciliationStatus status,
            String currency,
            ServiceWindow serviceWindow,
            BigDecimal acceptedAmount,
            BigDecimal authorizedVarianceTotal,
            BigDecimal billedInvoiceTotal,
            BigDecimal appliedCreditsTotal,
            BigDecimal residualAmount,
            Map<VarianceCategory, BigDecimal> varianceBreakdown,
            BigDecimal meteredContractedActualUsage,
            BigDecimal meteredForecastBaseline,
            BigDecimal meteredForecastVariance,
            BigDecimal offInvoiceRebateTotal,
            BigDecimal realizedMarginNetOfRebates,
            EvidenceLinks evidenceLinks,
            String responsibleQueue,
            boolean autoCreditIssued,
            boolean acceptedPriceMutated,
            boolean lastEventDeduplicated
    ) {
        public ReconciliationReport {
            EnumMap<VarianceCategory, BigDecimal> copy = new EnumMap<>(VarianceCategory.class);
            if (varianceBreakdown != null) {
                copy.putAll(varianceBreakdown);
            }
            varianceBreakdown = Collections.unmodifiableMap(copy);
        }
    }
}
