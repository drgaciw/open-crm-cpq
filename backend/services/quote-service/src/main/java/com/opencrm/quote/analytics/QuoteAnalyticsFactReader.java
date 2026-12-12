package com.opencrm.quote.analytics;

import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.DealType;
import com.opencrm.quote.quote.QuoteStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read-only port over tenant-scoped quote cycle and pricing facts (DRG-500 §5 integration boundary).
 * Keeps DRG-501 and DRG-502 analytics calculations independent of persistence so they can later
 * read from an event-stream projection store without altering calculation logic.
 */
public interface QuoteAnalyticsFactReader {

    List<QuoteFact> findQuoteFacts(String tenantId);

    record QuoteFact(
            Long id,
            String tenantId,
            QuoteStatus status,
            DealType dealType,
            String region,
            String currency,
            ApprovalState approvalState,
            String approvalTier,
            String ownerId,
            Instant createdAt,
            Instant updatedAt,
            Instant acceptedAt,
            BigDecimal subtotal,
            BigDecimal totalDiscount,
            BigDecimal totalAmount,
            String pricingWaterfallJson,
            List<LineFact> lines) {
    }

    record LineFact(
            String productExternalId,
            String productType,
            String lineItemType,
            String groupName,
            int quantity,
            BigDecimal listPrice,
            BigDecimal unitPrice,
            BigDecimal discountRate,
            BigDecimal discountAmount,
            BigDecimal netPrice,
            BigDecimal extendedAmount,
            BigDecimal marginFraction,
            String pricingWaterfallJson) {
    }
}
