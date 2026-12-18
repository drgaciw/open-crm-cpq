package com.opencrm.quote.analytics;

import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.quote.Quote;
import com.opencrm.quote.quote.QuoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Default JPA-backed implementation of {@link QuoteAnalyticsFactReader}.
 * Reads live quotes for a single verified tenant plus their non-deleted line items in one batch query.
 */
@Component
@RequiredArgsConstructor
public class JpaQuoteAnalyticsFactReader implements QuoteAnalyticsFactReader {

    private final QuoteRepository quoteRepository;
    private final QuoteLineItemRepository lineItemRepository;

    @Override
    public List<QuoteFact> findQuoteFacts(String tenantId) {
        List<Quote> quotes = quoteRepository.findByTenantIdAndDeletedFalseOrderByCreatedAtAsc(tenantId);
        if (quotes.isEmpty()) {
            return List.of();
        }
        List<Long> quoteIds = quotes.stream()
                .map(item -> item.getId())
                .filter(id -> id != null)
                .toList();

        Map<Long, List<LineFact>> linesByQuoteId = new LinkedHashMap<>();
        if (!quoteIds.isEmpty()) {
            List<QuoteLineItem> allLines = lineItemRepository
                    .findByQuoteIdInAndDeletedFalseOrderByQuoteIdAscSortOrderAsc(quoteIds);
            for (QuoteLineItem item : allLines) {
                if (item.getQuote() == null || item.getQuote().getId() == null) {
                    continue;
                }
                linesByQuoteId
                        .computeIfAbsent(item.getQuote().getId(), _ -> new ArrayList<>())
                        .add(toLineFact(item));
            }
        }

        List<QuoteFact> facts = new ArrayList<>(quotes.size());
        for (Quote quote : quotes) {
            List<LineFact> lines = quote.getId() != null
                    ? List.copyOf(linesByQuoteId.getOrDefault(quote.getId(), List.of()))
                    : List.of();
            facts.add(new QuoteFact(
                    quote.getId(),
                    quote.getTenantId(),
                    quote.getStatus(),
                    quote.getDealType(),
                    quote.getRegion(),
                    quote.getCurrency(),
                    quote.getApprovalState(),
                    quote.getApprovalTier(),
                    quote.getCreatedBy(),
                    quote.getCreatedAt(),
                    quote.getUpdatedAt(),
                    quote.getAcceptedAt(),
                    quote.getSubtotal(),
                    quote.getTotalDiscount(),
                    quote.getTotalAmount(),
                    quote.getPricingWaterfallJson(),
                    lines));
        }
        return List.copyOf(facts);
    }

    private static LineFact toLineFact(QuoteLineItem item) {
        return new LineFact(
                item.getProductExternalId(),
                item.getProductType(),
                item.getLineItemType(),
                item.getGroupName(),
                item.getQuantity(),
                item.getListPrice(),
                item.getUnitPrice(),
                item.getDiscountRate(),
                item.getDiscountAmount(),
                item.getNetPrice(),
                item.getExtendedAmount(),
                item.getMarginFraction(),
                item.getPricingWaterfallJson());
    }
}
