package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.client.PricingServiceClient;
import com.opencrm.quote.client.ProductServiceClient;
import com.opencrm.quote.event.QuoteEventPublisher;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemDto;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.QuoteRampStep;
import com.opencrm.quote.ramp.RampPricingSnapshot;
import com.opencrm.quote.ramp.RampScheduleException;
import com.opencrm.quote.ramp.RampScheduleGuard;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Quote calculate against the pricing contract for the named-seat volume example.
 * No Docker: pricing-service is a stub that returns the compiler's priced line.
 */
@Tag("unit")
@DisplayName("Named seat quote pricing and waterfall")
class NamedSeatQuotePricingTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private QuoteRepository quoteRepository;
    private QuoteLineItemRepository lineRepository;
    private PricingServiceClient pricing;
    private QuoteService quoteService;

    @BeforeEach
    void setUp() {
        quoteRepository = mock(QuoteRepository.class);
        lineRepository = mock(QuoteLineItemRepository.class);
        pricing = mock(PricingServiceClient.class);
        quoteService = new QuoteService(
                quoteRepository,
                Mappers.getMapper(QuoteMapper.class),
                mock(QuoteNumberGenerator.class),
                mock(QuoteEventPublisher.class),
                lineRepository,
                pricing,
                mock(ProductServiceClient.class),
                json,
                mock(OutboxEventPublisher.class),
                new CurrentActor("service:quote-service", false),
                mock(RampScheduleGuard.class));
        when(quoteRepository.save(any(Quote.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("named seats, 12 months, 500 x $100 reach pricing and the waterfall shows $88 / $44,000 plus server revision and reason")
    void namedSeatsReachTheEngineAndWaterfallShowsServerAttribution() throws Exception {
        Quote quote = quote();
        QuoteLineItem line = flatLine(quote, null, "SAAS_SEAT_NAMED");
        line.setMetadata("{\"policyVersion\":\"spoofed\",\"policyRule\":\"SPOOF\",\"revision\":\"spoofed-rev\"}");
        stubQuote(quote, line);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(priced(
                "SAAS_SEAT_NAMED",
                new BigDecimal("88"),
                new BigDecimal("44000"),
                List.of("DISC_VOLUME_NAMED_SEAT"),
                Map.of(
                        "revision", "spoofed-rev",
                        "reason", "spoofed-reason",
                        "policyVersion", 4,
                        "policyRule", "DISC_VOLUME_NAMED_SEAT",
                        "policyBefore", "100",
                        "policyAfter", "88"))));

        QuoteDto dto = quoteService.calculate(1L);

        Map<String, Object> sent = sentContext();
        assertThat(sent.get("durationInMonths")).isEqualTo(12);
        @SuppressWarnings("unchecked")
        Map<String, Object> sentLine = ((List<Map<String, Object>>) sent.get("lineItems")).getFirst();
        assertThat(sentLine.get("lineItemType")).isEqualTo("SAAS_SEAT_NAMED");
        assertThat(sentLine.get("quantity")).isEqualTo(500);
        assertThat((BigDecimal) sentLine.get("listPriceOverride")).isEqualByComparingTo("100");
        assertThat(json.writeValueAsString(sent)).doesNotContain("policyVersion", "policyRule", "spoofed");

        QuoteLineItemDto view = dto.getLineItems().getFirst();
        assertThat(view.getUnitPrice()).isEqualByComparingTo("88");
        assertThat(view.getExtendedAmount()).isEqualByComparingTo("44000");
        assertThat(view.getPricingRevision()).isEqualTo("4");
        assertThat(view.getPricingReason()).isEqualTo("DISC_VOLUME_NAMED_SEAT");
        assertThat(view.getPricingExplanationCode()).isEqualTo("DISC_VOLUME_NAMED_SEAT");

        var lineWaterfall = RampPricingSnapshot.read(line.getPricingWaterfallJson());
        assertThat(lineWaterfall.path("unitPrice").decimalValue()).isEqualByComparingTo("88");
        assertThat(lineWaterfall.path("extendedAmount").decimalValue()).isEqualByComparingTo("44000");
        assertThat(lineWaterfall.path("revision").asText()).isEqualTo("4");
        assertThat(lineWaterfall.path("reason").asText()).isEqualTo("DISC_VOLUME_NAMED_SEAT");
        assertThat(line.getPricingWaterfallJson()).doesNotContain("spoofed");

        var quoteWaterfall = RampPricingSnapshot.read(quote.getPricingWaterfallJson());
        assertThat(quoteWaterfall.path("policyVersion").asText()).isEqualTo("4");
        assertThat(quoteWaterfall.path("reason").asText()).isEqualTo("DISC_VOLUME_NAMED_SEAT");
        assertThat(quote.getPricingWaterfallJson()).doesNotContain("spoofed");
    }

    @Test
    @DisplayName("rules off still sends the quoted facts and records no revision or reason")
    void disabledRulesSendFactsWithoutAttribution() throws Exception {
        Quote quote = quote();
        QuoteLineItem line = flatLine(quote, "SAAS_SEAT_NAMED", "SAAS_SEAT_NAMED");
        stubQuote(quote, line);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(priced(
                "SAAS_SEAT_NAMED", new BigDecimal("100"), new BigDecimal("50000"), List.of(), Map.of())));

        QuoteDto dto = quoteService.calculate(1L);

        Map<String, Object> sentLine = sentLine();
        assertThat(sentContext().get("durationInMonths")).isEqualTo(12);
        assertThat(sentLine.get("lineItemType")).isEqualTo("SAAS_SEAT_NAMED");
        assertThat(sentLine.get("quantity")).isEqualTo(500);
        assertThat((BigDecimal) sentLine.get("listPriceOverride")).isEqualByComparingTo("100");

        QuoteLineItemDto view = dto.getLineItems().getFirst();
        assertThat(view.getUnitPrice()).isEqualByComparingTo("100");
        assertThat(view.getExtendedAmount()).isEqualByComparingTo("50000");
        assertThat(view.getPricingRevision()).isNull();
        assertThat(view.getPricingReason()).isNull();
        assertThat(view.getPricingExplanationCode()).isNull();
        assertThat(line.getPricingWaterfallJson()).isNull();
        assertThat(quote.getPricingWaterfallJson()).isNull();
    }

    @Test
    @DisplayName("a blank line type on an ordinary flat line sends the named-seat product type")
    void blankLineTypeUsesNamedSeatProductType() {
        Quote quote = quote();
        QuoteLineItem line = flatLine(quote, "SAAS_SEAT_NAMED", null);
        stubQuote(quote, line);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(priced(
                "SAAS_SEAT_NAMED", new BigDecimal("88"), new BigDecimal("44000"),
                List.of("DISC_VOLUME_NAMED_SEAT"), Map.of("policyVersion", 4))));

        quoteService.calculate(1L);

        assertThat(sentLine().get("lineItemType")).isEqualTo("SAAS_SEAT_NAMED");
    }

    @Test
    @DisplayName("an explicit subscription line type is not rewritten to the product type")
    void explicitSubscriptionTypeIsPreserved() {
        Quote quote = quote();
        QuoteLineItem line = flatLine(quote, "SAAS_SEAT_NAMED", "SUBSCRIPTION");
        stubQuote(quote, line);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(priced(
                "SUBSCRIPTION", new BigDecimal("100"), new BigDecimal("50000"), List.of(), Map.of())));

        quoteService.calculate(1L);

        assertThat(sentLine().get("lineItemType")).isEqualTo("SUBSCRIPTION");
    }

    @Test
    @DisplayName("a scheduled line keeps the price-book list path")
    void scheduledLineOmitsListPriceOverride() {
        Quote quote = quote();
        quote.setDurationInMonths(36);
        QuoteLineItem line = flatLine(quote, "SAAS_SEAT_NAMED", "SAAS_SEAT_NAMED");
        line.setBillingFrequency("MONTHLY");
        line.setRampSteps(new ArrayList<>());
        line.getRampSteps().add(QuoteRampStep.builder()
                .lineItem(line).sequence(1).startMonth(1).months(12).quantity(500)
                .priceBasis("ABSOLUTE").unitPrice(new BigDecimal("40")).build());
        stubQuote(quote, line);
        when(pricing.executePricing(anyMap())).thenReturn(ApiResponse.success(
                PricingExecuteView.builder().success(true).lineResults(List.of()).build()));

        assertThatThrownBy(() -> quoteService.calculate(1L)).isInstanceOf(RampScheduleException.class);
        Map<String, Object> sentLine = sentLine();
        assertThat(sentLine).doesNotContainKey("listPriceOverride");
        assertThat(sentLine.get("billingFrequency")).isEqualTo("MONTHLY");
        assertThat(sentLine.get("schedule")).isInstanceOf(List.class);
    }

    private void stubQuote(Quote quote, QuoteLineItem line) {
        if (quote.getLineItems() == null) {
            quote.setLineItems(new ArrayList<>());
        }
        quote.getLineItems().add(line);
        when(quoteRepository.findByIdAndDeletedFalse(1L)).thenReturn(Optional.of(quote));
        when(lineRepository.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(1L)).thenReturn(List.of(line));
    }

    private Map<String, Object> sentContext() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(pricing).executePricing(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sentLine() {
        return ((List<Map<String, Object>>) sentContext().get("lineItems")).getFirst();
    }

    private static Quote quote() {
        Quote quote = Quote.builder()
                .quoteNumber("Q-SEAT")
                .name("Named seats")
                .customerExternalId("CUST-1")
                .status(QuoteStatus.DRAFT)
                .currency("USD")
                .region("NA")
                .dealType(DealType.NEW)
                .durationInMonths(12)
                .build();
        quote.setId(1L);
        return quote;
    }

    private static QuoteLineItem flatLine(Quote quote, String productType, String lineItemType) {
        QuoteLineItem line = QuoteLineItem.builder()
                .quote(quote)
                .productExternalId("SEAT")
                .productName("Named seats")
                .productType(productType)
                .lineItemType(lineItemType)
                .quantity(500)
                .listPrice(new BigDecimal("100"))
                .unitPrice(new BigDecimal("100"))
                .netPrice(new BigDecimal("100"))
                .extendedAmount(new BigDecimal("50000"))
                .sortOrder(0)
                .lineNumber(1)
                .build();
        line.setId(7L);
        return line;
    }

    private static PricingExecuteView priced(String lineItemType, BigDecimal unit, BigDecimal extended,
                                             List<String> codes, Map<String, Object> metadata) {
        return PricingExecuteView.builder()
                .success(true)
                .lineResults(List.of(PricingLineResultView.builder()
                        .productExternalId("SEAT")
                        .lineItemType(lineItemType)
                        .quantity(500)
                        .listPrice(new BigDecimal("100"))
                        .unitPrice(unit)
                        .discountRate(new BigDecimal("0.12"))
                        .discountAmount(new BigDecimal("100").subtract(unit).multiply(new BigDecimal("500")))
                        .finalPrice(extended)
                        .explanationCodes(codes)
                        .metadata(metadata.isEmpty() ? null : metadata)
                        .build()))
                .build();
    }
}
