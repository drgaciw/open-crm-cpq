package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.QuoteRampStep;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuoteFinancialWireTest {
    @Test
    void calculationBindsPricingResultAndEmitsReconciledAcceptance() throws Exception {
        checkAcceptance("accepted-quote-financial.json", true);
    }

    @Test
    void flatSalePreservesAcceptanceWire() throws Exception {
        checkAcceptance("flat-quote-financial.json", false);
    }

    private void checkAcceptance(String scenario, boolean ramp) throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        var path = Path.of("../../contracts/scenarios", scenario);
        var fixture = mapper.readTree(path.toFile());
        var response = mapper.treeToValue(fixture.required("pricingResult"), PricingExecuteView.class);
        var quotes = mock(QuoteRepository.class);
        var lines = mock(QuoteLineItemRepository.class);
        var pricing = mock(PricingServiceClient.class);
        var dto = mock(QuoteMapper.class);
        var outbox = mock(OutboxEventPublisher.class);
        var service = new QuoteService(quotes, dto, mock(QuoteNumberGenerator.class), mock(QuoteEventPublisher.class),
                lines, pricing, mock(ProductServiceClient.class), mapper, outbox,
                new CurrentActor("service:quote-service", false), RampScheduleTestSupport.guard(lines, outbox));

        var quote = Quote.builder().uuid("b0000000-0000-4000-8000-000000000001")
                .tenantId("a0000000-0000-4000-8000-000000000001").quoteNumber("Q-100")
                .name("Two-year sale").customerExternalId("C-100").dealType(DealType.NEW)
                .currency("EUR").region("EU").status(QuoteStatus.DRAFT).durationInMonths(24)
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2028, 12, 31)).build();
        quote.setId(1L);
        // A prior schedule must not leak its closing run rate into a new scalar calculation.
        quote.setExitArr(new BigDecimal("999.00"));
        var seat = line(quote, 1, "SEAT", 3, "19.99");
        if (ramp) seat.setRampSteps(List.of(step(seat, 1, 3), step(seat, 2, 4)));
        var items = List.of(seat, line(quote, 2, "ADDON", 2, "12.34"));
        when(quotes.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(lines.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(items);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(response));
        when(quotes.save(quote)).thenReturn(quote);
        when(dto.toDto(quote)).thenReturn(QuoteDto.builder().id(1L).build());

        service.calculate(1L);
        if (!ramp) assertThat(quote.getExitArr()).isNull();
        assertThat(quote.getTotalAmount()).isEqualByComparingTo("84.65");
        assertThat(quote.getTcv()).isEqualByComparingTo(ramp ? "2271.48" : "2031.60");
        quote.setStatus(QuoteStatus.SENT);
        service.accept(1L);
        var captured = ArgumentCaptor.forClass(QuoteAcceptedEvent.class);
        verify(outbox).publish(eq("Quote"), eq("Q-100"), eq(EventContractRegistry.QUOTE_ACCEPTED_V1), captured.capture());
        var event = captured.getValue();
        assertThat(quote.getStatus()).isEqualTo(QuoteStatus.ACCEPTED);
        assertThat(event.getAcceptedAt()).isNotNull().isEqualTo(quote.getAcceptedAt());
        assertThat(event.getQuote().getAcceptedAt()).isEqualTo(quote.getAcceptedAt());
        // Normalize only the wall-clock value that acceptance assigns.
        Instant acceptedAt = Instant.parse("2026-12-01T00:00:00Z");
        event.setAcceptedAt(acceptedAt);
        event.getQuote().setAcceptedAt(acceptedAt);
        var actual = mapper.readTree(mapper.writeValueAsBytes(event));
        assertThat(actual).isEqualTo(fixture.required("quoteAccepted"));
    }

    private static QuoteLineItem line(Quote quote, int index, String product, int quantity, String price) {
        return QuoteLineItem.builder().id((long) index).quote(quote).sortOrder(index)
                .uuid("c0000000-0000-4000-8000-00000000000" + index).productExternalId(product)
                .productName(product).productType("SAAS_SEAT_NAMED").lineItemType("SUBSCRIPTION")
                .quantity(quantity).billingFrequency("MONTHLY").listPrice(new BigDecimal(price)).build();
    }

    private static QuoteRampStep step(QuoteLineItem line, int sequence, int quantity) {
        return QuoteRampStep.builder().lineItem(line).sequence(sequence).startMonth(sequence == 1 ? 1 : 13)
                .months(12).quantity(quantity).priceBasis("ABSOLUTE").unitPrice(line.getListPrice()).build();
    }
}
