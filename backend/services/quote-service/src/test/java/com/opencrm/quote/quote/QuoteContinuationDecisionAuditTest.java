package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DRG-564 unit verification for {@code commercial_decision_audit} persistence on direct single-line
 * and multi-line continuation authoring, plus fail-closed rollback when audit persistence fails.
 */
@Tag("unit")
@DisplayName("DRG-564 Continuation commercial_decision_audit persistence")
class QuoteContinuationDecisionAuditTest {

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private SubscriptionScheduleClient schedules;
    private QuoteRepository quotes;
    private QuoteLineItemRepository lines;
    private JdbcTemplate jdbc;
    private QuoteContinuationService service;
    private final AtomicLong lineIds = new AtomicLong(500L);

    @BeforeEach
    void setUp() {
        schedules = mock(SubscriptionScheduleClient.class);
        quotes = mock(QuoteRepository.class);
        lines = mock(QuoteLineItemRepository.class);
        jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        var numbers = mock(QuoteNumberGenerator.class);
        when(numbers.generate()).thenReturn("Q-AUD-1");
        var properties = new RampPricingProperties();
        properties.setEnabled(true);
        service = new QuoteContinuationService(
                schedules,
                quotes,
                lines,
                numbers,
                Mappers.getMapper(QuoteMapper.class),
                properties,
                new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander()),
                json,
                jdbc,
                new CurrentActor("service:quote-service", false),
                mock(RestClient.class));

        when(schedules.byNumber("SUB-AUD")).thenReturn(schedule());
        when(quotes.save(any())).thenAnswer(inv -> {
            Quote q = inv.getArgument(0);
            q.setId(42L);
            q.setUuid("quote-aud-uuid");
            return q;
        });
        when(lines.save(any())).thenAnswer(inv -> {
            QuoteLineItem item = inv.getArgument(0);
            item.setId(lineIds.incrementAndGet());
            item.setUuid(UUID.randomUUID().toString());
            return item;
        });
    }

    @Test
    void singleLineAuthorRecordsCompleteInputsAndOutputsAuditSnapshot() throws Exception {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.EXPANSION)
                .targetSubscriptionNumber("SUB-AUD")
                .sourceSubscriptionLineUuid("source-line-1")
                .observedRevision(7L)
                .customerExternalId("cust-aud")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .quantity(20)
                .build();

        service.author(request);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> inputsJson = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> outputsJson = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(
                sql.capture(),
                eq(42L),
                eq("Q-AUD-1"),
                eq(QuoteContinuationService.CONTINUATION_DRAFT),
                eq("service:quote-service"),
                eq(QuoteContinuationService.POLICY_ID),
                eq("EXPANSION"),
                eq(QuoteContinuationService.SINGLE_LINE_CONTINUATION),
                eq("SUB-AUD"),
                isNull(),
                inputsJson.capture(),
                outputsJson.capture());

        assertThat(sql.getValue()).isEqualTo(QuoteContinuationService.AUDIT_INSERT);

        JsonNode inputs = json.readTree(inputsJson.getValue());
        assertThat(inputs.get("targetSubscriptionNumber").asText()).isEqualTo("SUB-AUD");
        assertThat(inputs.get("observedRevision").asLong()).isEqualTo(7L);
        assertThat(inputs.get("customerExternalId").asText()).isEqualTo("cust-aud");
        assertThat(inputs.get("currency").asText()).isEqualTo("USD");
        assertThat(inputs.get("operation").asText()).isEqualTo("EXPANSION");
        assertThat(inputs.get("effectiveDate").asText()).isEqualTo("2028-07-15");
        assertThat(inputs.get("sourceSubscriptionLineUuid").asText()).isEqualTo("source-line-1");
        assertThat(inputs.get("quantity").asInt()).isEqualTo(20);

        JsonNode outputs = json.readTree(outputsJson.getValue());
        assertThat(outputs.get("quoteId").asLong()).isEqualTo(42L);
        assertThat(outputs.get("quoteNumber").asText()).isEqualTo("Q-AUD-1");
        assertThat(outputs.get("dealType").asText()).isEqualTo("EXPANSION");
        assertThat(outputs.get("status").asText()).isEqualTo("DRAFT");
        assertThat(outputs.get("startDate").asText()).isEqualTo("2028-08-01");
        assertThat(outputs.get("endDate").asText()).isEqualTo("2029-12-31");
        assertThat(outputs.get("termMonths").asInt()).isEqualTo(17);
        assertThat(new BigDecimal(outputs.get("tcv").asText())).isPositive();
        assertThat(outputs.get("initialProration").isObject()).isTrue();
        assertThat(outputs.get("periods").isArray()).isTrue();
        assertThat(outputs.get("periods")).hasSize(2);
    }

    @Test
    void multiLineAuthorUpdateAddRemoveRecordsPerLineInputsAndOutputsAuditSnapshot() throws Exception {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-AUD")
                .observedRevision(7L)
                .customerExternalId("cust-aud")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(30)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .productName("Analytics Add-on")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(5)
                                .unitPrice(new BigDecimal("25.00"))
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-2")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build()))
                .build();

        service.author(request);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> inputsJson = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> outputsJson = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(
                sql.capture(),
                eq(42L),
                eq("Q-AUD-1"),
                eq(QuoteContinuationService.MULTI_LINE_CONTINUATION_DRAFT),
                eq("service:quote-service"),
                eq(QuoteContinuationService.POLICY_ID),
                eq("AMENDMENT"),
                eq(QuoteContinuationService.MULTI_LINE_CONTINUATION),
                eq("SUB-AUD"),
                isNull(),
                inputsJson.capture(),
                outputsJson.capture());

        assertThat(sql.getValue()).isEqualTo(QuoteContinuationService.AUDIT_INSERT);

        JsonNode inputs = json.readTree(inputsJson.getValue());
        assertThat(inputs.get("targetSubscriptionNumber").asText()).isEqualTo("SUB-AUD");
        assertThat(inputs.get("effectiveDate").asText()).isEqualTo("2028-07-15");
        assertThat(inputs.get("lines")).hasSize(3);
        assertThat(inputs.get("lines").get(0).get("action").asText()).isEqualTo("UPDATE");
        assertThat(inputs.get("lines").get(0).get("sourceSubscriptionLineUuid").asText()).isEqualTo("source-line-1");
        assertThat(inputs.get("lines").get(0).get("quantity").asInt()).isEqualTo(30);
        assertThat(inputs.get("lines").get(1).get("action").asText()).isEqualTo("ADD");
        assertThat(inputs.get("lines").get(1).get("productExternalId").asText()).isEqualTo("addon-sku");
        assertThat(inputs.get("lines").get(1).get("unitPrice").asText()).isEqualTo("25.00");
        assertThat(inputs.get("lines").get(2).get("action").asText()).isEqualTo("REMOVE");
        assertThat(inputs.get("lines").get(2).get("sourceSubscriptionLineUuid").asText()).isEqualTo("source-line-2");

        JsonNode outputs = json.readTree(outputsJson.getValue());
        assertThat(outputs.get("quoteId").asLong()).isEqualTo(42L);
        assertThat(outputs.get("quoteNumber").asText()).isEqualTo("Q-AUD-1");
        assertThat(outputs.get("dealType").asText()).isEqualTo("AMENDMENT");
        assertThat(outputs.get("status").asText()).isEqualTo("DRAFT");
        assertThat(outputs.get("lineCount").asInt()).isEqualTo(3);
        assertThat(outputs.get("lines")).hasSize(3);
        assertThat(outputs.get("lines").get(0).get("lineNumber").asInt()).isEqualTo(1);
        assertThat(outputs.get("lines").get(0).get("action").asText()).isEqualTo("UPDATE");
        assertThat(outputs.get("lines").get(0).get("initialProration").isObject()).isTrue();
        assertThat(outputs.get("lines").get(0).get("periodCount").asInt()).isEqualTo(2);
        assertThat(outputs.get("lines").get(1).get("lineNumber").asInt()).isEqualTo(2);
        assertThat(outputs.get("lines").get(1).get("action").asText()).isEqualTo("ADD");
        assertThat(outputs.get("lines").get(1).get("productExternalId").asText()).isEqualTo("addon-sku");
        assertThat(outputs.get("lines").get(1).get("initialUnitPrice").asText()).isEqualTo("25.00");
        assertThat(outputs.get("lines").get(2).get("lineNumber").asInt()).isEqualTo(3);
        assertThat(outputs.get("lines").get(2).get("action").asText()).isEqualTo("REMOVE");
        assertThat(outputs.get("lines").get(2).get("initialProration").isNull()).isTrue();
    }

    @Test
    void multiLineAuditKeepsEveryRatePeriodPerLineSoLaterSegmentRatesCanBeReplayed() throws Exception {
        when(schedules.byNumber("SUB-AUD")).thenReturn(scheduleWithDistinctRatesPerLine());
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-AUD")
                .observedRevision(7L)
                .customerExternalId("cust-aud")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(30)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-2")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(12)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-sku")
                                .productName("Analytics Add-on")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(5)
                                .unitPrice(new BigDecimal("25.00"))
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-3")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build()))
                .build();

        service.author(request);

        ArgumentCaptor<String> outputsJson = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), isNull(), any(),
                outputsJson.capture());

        JsonNode lineOutputs = json.readTree(outputsJson.getValue()).get("lines");
        assertThat(lineOutputs).hasSize(4);

        JsonNode first = periodsOf(lineOutputs.get(0), "UPDATE", 2);
        assertPeriod(first.get(0), 1, 1, 5, 30, "45");
        assertPeriod(first.get(1), 2, 6, 12, 30, "50");

        JsonNode second = periodsOf(lineOutputs.get(1), "UPDATE", 2);
        assertPeriod(second.get(0), 1, 1, 8, 12, "20");
        assertPeriod(second.get(1), 2, 9, 9, 12, "23");

        JsonNode added = periodsOf(lineOutputs.get(2), "ADD", 1);
        assertPeriod(added.get(0), 1, 1, 17, 5, "25");

        JsonNode removed = periodsOf(lineOutputs.get(3), "REMOVE", 2);
        assertPeriod(removed.get(0), 1, 1, 11, 0, "70");
        assertPeriod(removed.get(1), 2, 12, 6, 0, "77");
    }

    private static JsonNode periodsOf(JsonNode line, String action, int count) {
        assertThat(line.get("action").asText()).isEqualTo(action);
        JsonNode periods = line.path("periods");
        assertThat(periods.isArray()).as("per-line rate periods are persisted").isTrue();
        assertThat(periods).hasSize(count);
        assertThat(line.get("periodCount").asInt()).isEqualTo(count);
        return periods;
    }

    private static void assertPeriod(JsonNode period, int sequence, int startMonth, int months, int quantity,
                                     String unitPrice) {
        assertThat(period.get("sequence").asInt()).isEqualTo(sequence);
        assertThat(period.get("startMonth").asInt()).isEqualTo(startMonth);
        assertThat(period.get("months").asInt()).isEqualTo(months);
        assertThat(period.get("quantity").asInt()).isEqualTo(quantity);
        assertThat(period.get("unitPrice").decimalValue()).isEqualByComparingTo(unitPrice);
    }

    @Test
    void singleLineAuthorFailsClosedWhenAuditRowNotInserted() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.EXPANSION)
                .targetSubscriptionNumber("SUB-AUD")
                .sourceSubscriptionLineUuid("source-line-1")
                .observedRevision(7L)
                .customerExternalId("cust-aud")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .quantity(20)
                .build();

        assertThatThrownBy(() -> service.author(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Continuation commercial decision was not recorded");
    }

    @Test
    void multiLineAuthorFailsClosedWhenAuditRowNotInserted() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-AUD")
                .observedRevision(7L)
                .customerExternalId("cust-aud")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("source-line-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(60)
                                .build()))
                .build();

        assertThatThrownBy(() -> service.author(request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Multi-line continuation commercial decision was not recorded");
    }

    /** Three sourced lines whose rates change on different dates, so borrowed periods cannot pass unnoticed. */
    private static SubscriptionScheduleView scheduleWithDistinctRatesPerLine() {
        SubscriptionScheduleView view = schedule();
        SubscriptionScheduleView.Line first = view.getLines().get(0);
        SubscriptionScheduleView.Line second = view.getLines().get(1);
        second.setPeriods(List.of(
                ratePeriod(1, LocalDate.of(2027, 1, 1), LocalDate.of(2029, 3, 31), 10, 20),
                ratePeriod(2, LocalDate.of(2029, 4, 1), LocalDate.of(2029, 12, 31), 10, 23)));
        SubscriptionScheduleView.Line third = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("source-line-3")
                .productExternalId("product-storage")
                .productName("Storage Pack")
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(List.of(
                        ratePeriod(1, LocalDate.of(2027, 1, 1), LocalDate.of(2029, 6, 30), 4, 70),
                        ratePeriod(2, LocalDate.of(2029, 7, 1), LocalDate.of(2029, 12, 31), 4, 77)))
                .build();
        view.setLines(List.of(first, second, third));
        return view;
    }

    private static SubscriptionScheduleView.Period ratePeriod(int sequence, LocalDate start, LocalDate end,
                                                              int quantity, int unitPrice) {
        int months = (int) ChronoUnit.MONTHS.between(start, end.plusDays(1));
        BigDecimal monthly = BigDecimal.valueOf((long) quantity * unitPrice);
        return SubscriptionScheduleView.Period.builder()
                .sequence(sequence)
                .startMonth((int) ChronoUnit.MONTHS.between(LocalDate.of(2027, 1, 1), start) + 1)
                .months(months)
                .quantity(quantity)
                .startDate(start)
                .endDate(end)
                .netUnitPrice(BigDecimal.valueOf(unitPrice))
                .netMonthly(monthly)
                .periodAmount(monthly.multiply(BigDecimal.valueOf(months)))
                .build();
    }

    private static SubscriptionScheduleView schedule() {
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
                .subscriptionNumber("SUB-AUD")
                .customerId("cust-aud")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2029, 12, 31))
                .commercialRevision(7L)
                .lines(List.of(line1, line2))
                .build();
    }
}
