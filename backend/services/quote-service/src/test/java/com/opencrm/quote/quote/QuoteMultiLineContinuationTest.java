package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampEscalatorExpander;
import com.opencrm.quote.ramp.RampPricingProperties;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleValidator;
import com.opencrm.security.CurrentActor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-536 unit tests for backward-compatible multi-line continuation planning, authoring,
 * validation, duplicate-source refusal, multiple ADD same-SKU support, and tampering rejection.
 */
@Tag("unit")
@DisplayName("DRG-536 Multi-line continuation authoring and validation")
class QuoteMultiLineContinuationTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private SubscriptionScheduleClient schedules;
    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private JdbcTemplate jdbc;
    private QuoteContinuationService service;
    private SubscriptionScheduleView target;
    private Quote savedQuote;
    private final AtomicLong lineIds = new AtomicLong(100L);

    @BeforeEach
    void setUp() {
        schedules = mock(SubscriptionScheduleClient.class);
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        var numbers = mock(QuoteNumberGenerator.class);
        when(numbers.generate()).thenReturn("Q-MULTI-1");
        var properties = new RampPricingProperties();
        properties.setEnabled(true);
        var mapper = Mappers.getMapper(QuoteMapper.class);
        service = new QuoteContinuationService(
                schedules, quotes, lines, numbers, mapper, properties,
                new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander()),
                json, jdbc, new CurrentActor("service:quote-service", false), mock(RestClient.class));

        target = twoSourceSchedule();
        when(schedules.byNumber("SUB-MULTI")).thenReturn(target);
        when(quotes.save(any())).thenAnswer(inv -> {
            savedQuote = inv.getArgument(0);
            savedQuote.setId(1L);
            savedQuote.setUuid("quote-multi-uuid");
            return savedQuote;
        });
        when(lines.save(any())).thenAnswer(inv -> {
            QuoteLineItem item = inv.getArgument(0);
            item.setId(lineIds.incrementAndGet());
            item.setUuid(UUID.randomUUID().toString());
            return item;
        });
    }

    @Test
    void multiLineUpdatePlusTwoSameSkuAddLinesAuthorsAndValidatesCleanly() {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-multi")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(70)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .productName("Analytics Add-on (Dept A)")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(10)
                                .unitPrice(new BigDecimal("25.00"))
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .productName("Analytics Add-on (Dept B)")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(5)
                                .unitPrice(new BigDecimal("25.00"))
                                .build()))
                .build();

        assertThat(request.isMultiLine()).isTrue();
        assertThat(request.continuationIdentitiesPresent()).isTrue();

        QuoteContinuationPolicy.MultiLinePlan multiPlan = service.previewMultiLine(request);
        assertThat(multiPlan.lines()).hasSize(3);
        assertThat(multiPlan.startDate()).isEqualTo(LocalDate.of(2028, 7, 1));
        assertThat(multiPlan.endDate()).isEqualTo(LocalDate.of(2029, 12, 31));
        assertThat(multiPlan.termMonths()).isEqualTo(18);
        // Line 1 (UPDATE 70: 6*$45*70 + 12*$50*70 = 18900 + 42000 = 60900)
        // Line 2 (ADD 10 @ $25 * 18 = 4500), Line 3 (ADD 5 @ $25 * 18 = 2250) -> Total = 67650.00
        assertThat(multiPlan.tcv()).isEqualByComparingTo("67650.00");

        QuoteContinuationPolicy.Plan summary = service.preview(request);
        assertThat(summary.tcv()).isEqualByComparingTo("67650.00");

        QuoteDto authored = service.author(request);
        assertThat(authored.getDealType()).isEqualTo(DealType.AMENDMENT);
        assertThat(authored.getLineItems()).hasSize(3);
        assertThat(savedQuote.getLineItems()).extracting(quoteLineItem -> quoteLineItem.getLineNumber()).containsExactly(1, 2, 3);
        assertThat(savedQuote.getLineItems()).extracting(quoteLineItem -> quoteLineItem.getSourceSubscriptionLineUuid())
                .containsExactly("source-line-1", null, null);
        assertThat(savedQuote.getLineItems()).extracting(quoteLineItem -> quoteLineItem.getProductExternalId())
                .containsExactly("product-core", "addon-sku", "addon-sku");
        verify(jdbc).update(eq(QuoteContinuationService.AUDIT_INSERT), eq(1L), eq("Q-MULTI-1"),
                eq(QuoteContinuationService.MULTI_LINE_CONTINUATION_DRAFT), eq("service:quote-service"),
                eq(QuoteContinuationService.POLICY_ID), eq("AMENDMENT"),
                eq(QuoteContinuationService.MULTI_LINE_CONTINUATION), eq("SUB-MULTI"), isNull(),
                contains("\"productExternalId\":\"addon-sku\""), contains("\"lineCount\":3"));

        QuoteContinuationPolicy.Plan validated = service.validate(savedQuote, savedQuote.getLineItems());
        assertThat(validated.tcv()).isEqualByComparingTo("67650.00");
    }

    @Test
    void multiLineUpdateRemoveAndMidMonthProratedAddValidatesEndToEnd() {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-multi")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .quantity(20) // defaults action to UPDATE
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-2")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(4)
                                .unitPrice(new BigDecimal("30.00"))
                                .build()))
                .build();

        service.author(request);
        assertThat(savedQuote.getLineItems()).hasSize(3);
        assertThat(savedQuote.getLineItems().get(0).getInitialProrationJson()).isNotNull();
        assertThat(savedQuote.getLineItems().get(1).getInitialProrationJson()).isNull();
        assertThat(savedQuote.getLineItems().get(1).getQuantity()).isPositive();
        assertThat(savedQuote.getLineItems().get(1).getRampSteps()).allSatisfy(step ->
                assertThat(step.getQuantity()).isZero());
        assertThat(savedQuote.getLineItems().get(2).getInitialProrationJson()).isNotNull();

        QuoteContinuationPolicy.Plan validated = service.validate(savedQuote, savedQuote.getLineItems());
        assertThat(validated.startDate()).isEqualTo(LocalDate.of(2028, 8, 1));
        assertThat(validated.termMonths()).isEqualTo(17);
    }

    @Test
    void duplicateSourceLineUuidIsRejectedWith409SubscriptionContinuationInvalid() {
        QuoteContinuationRequest duplicate = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-multi")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(60)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build()))
                .build();

        assertThatThrownBy(() -> service.author(duplicate))
                .isInstanceOf(BusinessException.class)
                .satisfies(err -> {
                    BusinessException ex = (BusinessException) err;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo("SUBSCRIPTION_CONTINUATION_INVALID");
                });
    }

    @Test
    void tamperedExtraOrMissingMultiLineQuoteFailsValidation() {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-multi")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(60)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(5)
                                .unitPrice(new BigDecimal("25.00"))
                                .build()))
                .build();

        service.author(request);

        // Missing line rejected
        assertThatThrownBy(() -> service.validate(savedQuote, List.of(savedQuote.getLineItems().getFirst())))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "SUBSCRIPTION_CONTINUATION_INVALID");

        // Extra line rejected
        List<QuoteLineItem> withExtra = new ArrayList<>(savedQuote.getLineItems());
        withExtra.add(QuoteLineItem.builder().quote(savedQuote).lineNumber(3).productExternalId("extra")
                .lineItemType("SAAS_SEAT_NAMED").productType("SAAS_SEAT_NAMED").billingFrequency("MONTHLY")
                .quantity(1).listPrice(BigDecimal.TEN).build());
        assertThatThrownBy(() -> service.validate(savedQuote, withExtra))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "SUBSCRIPTION_CONTINUATION_INVALID");

        // Tampered unit price on ADD ramp step rejected
        savedQuote.getLineItems().get(1).getRampSteps().getFirst().setUnitPrice(new BigDecimal("1.00"));
        assertThatThrownBy(() -> service.validate(savedQuote, savedQuote.getLineItems()))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "SUBSCRIPTION_CONTINUATION_INVALID");
    }

    @Test
    void legacySingleLineRequestRemains100PercentBackwardCompatible() throws Exception {
        String legacyJson = """
                {
                  "operation": "AMENDMENT",
                  "targetSubscriptionNumber": "SUB-MULTI",
                  "sourceSubscriptionLineUuid": "source-line-1",
                  "observedRevision": 7,
                  "customerExternalId": "cust-multi",
                  "currency": "USD",
                  "quantity": 70,
                  "effectiveDate": "2028-07-01"
                }
                """;
        QuoteContinuationRequest parsed = json.readValue(legacyJson, QuoteContinuationRequest.class);
        assertThat(parsed.isMultiLine()).isFalse();
        assertThat(parsed.continuationIdentitiesPresent()).isTrue();

        QuoteDto authored = service.author(parsed);
        assertThat(authored.getLineItems()).hasSize(1);
        assertThat(service.validate(savedQuote, savedQuote.getLineItems()).tcv()).isEqualByComparingTo("60900.00");
    }

    private static SubscriptionScheduleView twoSourceSchedule() {
        var line1 = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("source-line-1")
                .productExternalId("product-core")
                .productName("Core Seats")
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(new ArrayList<>())
                .build();
        var line2 = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("source-line-2")
                .productExternalId("product-support")
                .productName("Support Pack")
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(new ArrayList<>())
                .build();
        for (int i = 0; i < 3; i++) {
            line1.getPeriods().add(SubscriptionScheduleView.Period.builder()
                    .sequence(i + 1).startMonth(i * 12 + 1).months(12).quantity(50)
                    .startDate(LocalDate.of(2027 + i, 1, 1)).endDate(LocalDate.of(2027 + i, 12, 31))
                    .netUnitPrice(BigDecimal.valueOf(40 + i * 5))
                    .netMonthly(BigDecimal.valueOf(2000 + i * 250))
                    .periodAmount(BigDecimal.valueOf(24000 + i * 3000))
                    .build());
            line2.getPeriods().add(SubscriptionScheduleView.Period.builder()
                    .sequence(i + 1).startMonth(i * 12 + 1).months(12).quantity(10)
                    .startDate(LocalDate.of(2027 + i, 1, 1)).endDate(LocalDate.of(2027 + i, 12, 31))
                    .netUnitPrice(BigDecimal.valueOf(20))
                    .netMonthly(BigDecimal.valueOf(200))
                    .periodAmount(BigDecimal.valueOf(2400))
                    .build());
        }
        return SubscriptionScheduleView.builder()
                .subscriptionNumber("SUB-MULTI")
                .customerId("cust-multi")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2029, 12, 31))
                .commercialRevision(7L)
                .lines(List.of(line1, line2))
                .build();
    }
}
