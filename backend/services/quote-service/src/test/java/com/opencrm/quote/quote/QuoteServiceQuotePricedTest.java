package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuotePricedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-449 / BC-05-03 RequestPricing: calculate stores each line's price elements, including the cost-basis margin
 * pricing returns for it, and emits exactly one QuotePriced v1 outbox row per successful pricing.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DRG-449: calculate stores line margin and emits QuotePriced")
class QuoteServiceQuotePricedTest {

    @Mock private QuoteRepository quoteRepository;
    @Mock private QuoteMapper quoteMapper;
    @Mock private QuoteNumberGenerator quoteNumberGenerator;
    @Mock private QuoteEventPublisher eventPublisher;
    @Mock private QuoteLineItemRepository quoteLineItemRepository;
    @Mock private PricingServiceClient pricingServiceClient;
    @Mock private ProductServiceClient productServiceClient;
    @Mock private OutboxEventPublisher outboxEventPublisher;

    private QuoteService quoteService;

    @BeforeEach
    void setUp() {
        quoteService = new QuoteService(quoteRepository, quoteMapper, quoteNumberGenerator, eventPublisher,
                quoteLineItemRepository, pricingServiceClient, productServiceClient, new ObjectMapper(),
                outboxEventPublisher, new CurrentActor("service:quote-service", false),
                RampScheduleTestSupport.guard(quoteLineItemRepository, outboxEventPublisher));
    }

    @Test
    @DisplayName("AC1/AC2: one QuotePriced row with the stored totals and per-line list, discount, net and margin")
    void calculateEmitsQuotePricedWithLineFigures() {
        Quote quote = draftQuote();
        QuoteLineItem seat = line(quote, 7L, 1, "PROD-SEAT", 5, "100.00");
        QuoteLineItem support = line(quote, 8L, 2, "PROD-SUPPORT", 1, "200.00");
        stub(quote, List.of(seat, support), List.of(
                result("PROD-SEAT", "100.00", "50.00", "450.00",
                        Map.of("margin", Map.of("lineIndex", 0, "marginFraction", 0.35, "source", "cost-basis"))),
                result("PROD-SUPPORT", "200.00", "0", "200.00",
                        Map.of("margin", Map.of("lineIndex", 1, "missingCostReason", "COST_MISSING")))));

        quoteService.calculate(1L);

        assertThat(seat.getMarginFraction()).isEqualByComparingTo("0.35");
        assertThat(support.getMarginFraction()).isNull();

        ArgumentCaptor<QuotePricedEvent> captor = ArgumentCaptor.forClass(QuotePricedEvent.class);
        verify(outboxEventPublisher, times(1)).publish(eq("Quote"), eq("1"),
                eq(EventContractRegistry.QUOTE_PRICED_V1), captor.capture(), any(UUID.class));
        QuotePricedEvent event = captor.getValue();
        assertThat(event.getEventType()).isEqualTo("QuotePriced");
        assertThat(event.getEventVersion()).isEqualTo(1);
        assertThat(event.getEventId()).isNotBlank();
        assertThat(event.getOccurredAt()).isNotNull();
        assertThat(event.getQuoteId()).isEqualTo("1");
        assertThat(event.getQuoteNumber()).isEqualTo("Q-1");
        assertThat(event.getTenantId()).isEqualTo("tenant-a");
        assertThat(event.getCurrency()).isEqualTo("USD");
        assertThat(event.getSubtotal()).isEqualByComparingTo("700.00");
        assertThat(event.getTotalDiscount()).isEqualByComparingTo("50.00");
        assertThat(event.getTotalAmount()).isEqualByComparingTo("650.00");
        assertThat(event.getApprovalState()).isEqualTo("APPROVED");
        assertThat(event.getLines()).hasSize(2);
        QuotePricedEvent.PricedLine first = event.getLines().getFirst();
        assertThat(first.getLineItemId()).isEqualTo("7");
        assertThat(first.getLineNumber()).isEqualTo(1);
        assertThat(first.getProductExternalId()).isEqualTo("PROD-SEAT");
        assertThat(first.getQuantity()).isEqualTo(5);
        assertThat(first.getListPrice()).isEqualByComparingTo("100.00");
        assertThat(first.getDiscountAmount()).isEqualByComparingTo("50.00");
        assertThat(first.getNetPrice()).isEqualByComparingTo("90.0000");
        assertThat(first.getExtendedAmount()).isEqualByComparingTo("450.00");
        assertThat(first.getMarginFraction()).isEqualByComparingTo("0.35");
        assertThat(event.getLines().get(1).getMarginFraction()).isNull();
    }

    @Test
    @DisplayName("AC2: a placeholder result (no line margin) clears a margin stored by an earlier pricing")
    void placeholderResultClearsEarlierMargin() {
        Quote quote = draftQuote();
        QuoteLineItem seat = line(quote, 7L, 1, "PROD-SEAT", 5, "100.00");
        seat.setMarginFraction(new BigDecimal("0.4"));
        stub(quote, List.of(seat), List.of(result("PROD-SEAT", "100.00", "0", "500.00", null)));

        quoteService.calculate(1L);

        assertThat(seat.getMarginFraction()).isNull();
    }

    @Test
    @DisplayName("AC1: each successful calculate is its own QuotePriced, with a fresh event id")
    void everyCalculateEmitsItsOwnEvent() {
        Quote quote = draftQuote();
        QuoteLineItem seat = line(quote, 7L, 1, "PROD-SEAT", 5, "100.00");
        stub(quote, List.of(seat), List.of(result("PROD-SEAT", "100.00", "0", "500.00", null)));

        quoteService.calculate(1L);
        quoteService.calculate(1L);

        ArgumentCaptor<QuotePricedEvent> captor = ArgumentCaptor.forClass(QuotePricedEvent.class);
        ArgumentCaptor<UUID> ids = ArgumentCaptor.forClass(UUID.class);
        verify(outboxEventPublisher, times(2)).publish(eq("Quote"), eq("1"),
                eq(EventContractRegistry.QUOTE_PRICED_V1), captor.capture(), ids.capture());
        assertThat(ids.getAllValues().get(0)).isNotEqualTo(ids.getAllValues().get(1));
        assertThat(captor.getAllValues().get(0).getEventId()).isEqualTo(ids.getAllValues().get(0).toString());
    }

    @Test
    @DisplayName("AC1: a calculate that fails writes no QuotePriced")
    void failedCalculateEmitsNothing() {
        Quote quote = draftQuote();
        QuoteLineItem seat = line(quote, 7L, 1, "PROD-SEAT", 5, "100.00");
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(seat));
        PricingExecuteView mismatched = PricingExecuteView.builder().success(true)
                .lineResults(List.of(result("PROD-OTHER", "1", "0", "1", null))).build();
        when(pricingServiceClient.executePricing(anyMap())).thenReturn(ApiResponse.success(mismatched, "ok"));

        assertThatThrownBy(() -> quoteService.calculate(1L)).isInstanceOf(BusinessException.class);

        verify(outboxEventPublisher, never()).publish(any(), any(),
                eq(EventContractRegistry.QUOTE_PRICED_V1), any(), any(UUID.class));
    }

    private void stub(Quote quote, List<QuoteLineItem> lines, List<PricingLineResultView> results) {
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(quoteLineItemRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(lines);
        PricingExecuteView pricing = PricingExecuteView.builder().success(true).approvalState("APPROVED")
                .lineResults(results).build();
        when(pricingServiceClient.executePricing(anyMap())).thenReturn(ApiResponse.success(pricing, "ok"));
        when(quoteRepository.save(quote)).thenReturn(quote);
        when(quoteMapper.toDto(quote)).thenReturn(QuoteDto.builder().id(1L).quoteNumber("Q-1").build());
    }

    private static PricingLineResultView result(String product, String list, String discount, String fin,
                                                Map<String, Object> metadata) {
        return PricingLineResultView.builder().productExternalId(product).lineItemType("SUBSCRIPTION")
                .listPrice(new BigDecimal(list)).unitPrice(new BigDecimal(list))
                .discountAmount(new BigDecimal(discount)).finalPrice(new BigDecimal(fin))
                .metadata(metadata).build();
    }

    private static Quote draftQuote() {
        Quote quote = Quote.builder().quoteNumber("Q-1").name("Test").customerExternalId("CUST-1")
                .status(QuoteStatus.DRAFT).currency("USD").region("NA").durationInMonths(12).build();
        quote.setId(1L);
        quote.setTenantId("tenant-a");
        return quote;
    }

    private static QuoteLineItem line(Quote quote, Long id, int number, String product, int quantity, String list) {
        QuoteLineItem line = QuoteLineItem.builder().quote(quote).lineNumber(number).productExternalId(product)
                .lineItemType("SUBSCRIPTION").quantity(quantity).listPrice(new BigDecimal(list)).build();
        line.setId(id);
        return line;
    }
}
