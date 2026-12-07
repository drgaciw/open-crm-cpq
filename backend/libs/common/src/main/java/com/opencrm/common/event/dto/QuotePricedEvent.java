package com.opencrm.common.event.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Event published when a quote is priced (DRG-449 / BC-05-03: RequestPricing).
 * Topic: {@code cpq.quote.priced}.
 *
 * <p>Written to the outbox in the same transaction as the priced lines and totals, by quote-service's single emission
 * point ({@code QuoteService.calculate}). Every successful calculate is a new pricing of the quote, so each carries
 * its own {@link #eventId}; a calculate that fails writes nothing.
 *
 * <p>The totals and per-line figures are the ones quote-service stored from pricing-service's result. A line's
 * {@code marginFraction} is the cost-basis margin pricing returned for it (0.35 = 35%), absent when pricing
 * derived none, for example under the placeholder margin source or on a missing cost.
 *
 * <p>Additive and {@code NON_NULL}: a consumer built against an older copy of this class keeps working when a field
 * is added.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class QuotePricedEvent {

    public static final String EVENT_TYPE = "QuotePriced";
    public static final int EVENT_VERSION = 1;

    private String eventId;
    private String eventType;
    private Integer eventVersion;
    private Instant occurredAt;

    private String quoteId;
    private String quoteUuid;
    private String quoteNumber;

    /** The quote's stored tenant ({@code quotes.tenant_id}); never the caller's. Omitted when the quote has none. */
    private String tenantId;

    /** The quote's optimistic version after the priced state was flushed. */
    private Long quoteVersion;

    private String currency;
    private BigDecimal subtotal;
    private BigDecimal totalDiscount;
    private BigDecimal totalAmount;

    /** The approval state and tier pricing returned, when it returned one. */
    private String approvalState;
    private String approvalTier;

    /** The priced active lines, in display order. */
    private List<PricedLine> lines;

    /** One priced line. */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PricedLine {
        private String lineItemId;
        private String lineItemUuid;
        private Integer lineNumber;
        private String productExternalId;
        private Integer quantity;
        private BigDecimal listPrice;
        private BigDecimal discountAmount;
        private BigDecimal netPrice;
        private BigDecimal extendedAmount;
        /** Cost-basis margin as a fraction; absent when pricing derived none. */
        private BigDecimal marginFraction;
    }
}
