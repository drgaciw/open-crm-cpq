package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * P01: a mid-month, multi-line continuation reconciles to zero difference from the persisted
 * {@code commercial_decision_audit} row alone: every line's proration plus {@code periods} equals
 * that line's recorded TCV, and the lines add up to the recorded quote TCV.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = QuoteMultiLineContinuationIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.properties.hibernate.default_schema=quote",
        "spring.flyway.enabled=true",
        "spring.flyway.schemas=quote",
        "spring.flyway.default-schema=quote",
        "opencrm.pricing.ramp.enabled=true",
        "spring.datasource.hikari.maximum-pool-size=2",
        "spring.datasource.hikari.minimum-idle=1",
        "spring.autoconfigure.exclude=com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
})
@DisplayName("P01 prorated multi-line continuation audit reconciliation on PostgreSQL 16")
class QuoteProratedAuditReconciliationIntegrationTest {

    private static final String SUBSCRIPTION = "SUB-PG-P01";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=quote");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private QuoteContinuationService continuations;

    @Autowired
    private QuoteRepository quotes;

    @Autowired
    private QuoteLineItemRepository lineItems;

    @Autowired
    private SubscriptionScheduleClient schedules;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private final ObjectMapper json = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @BeforeEach
    void setUp() {
        reset(schedules);
        when(schedules.byNumber(SUBSCRIPTION)).thenReturn(schedule());
    }

    /** One persisted line as expected from the approved rule: days/days HALF_UP, then whole months. */
    private record Expected(String action, String proration, String periods, String tcv, int periodCount) {}

    @Test
    void midMonthMultiLinePersistedAuditReconcilesToZeroDifference() throws Exception {
        QuoteDto authored = continuations.author(QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber(SUBSCRIPTION)
                .observedRevision(7L)
                .customerExternalId("cust-pg")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(70)
                                .build(),
                        add("Analytics Pack A", 10),
                        add("Analytics Pack B", 5),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-2")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build()))
                .build());

        String stored = jdbc.queryForObject(
                "SELECT outputs_json::text FROM quote.commercial_decision_audit WHERE quote_id = ?",
                String.class, authored.getId());
        JsonNode outputs = json.readTree(stored);
        LocalDate endDate = LocalDate.parse(outputs.get("endDate").asText());

        // July 2028: 17 of 31 days. Line rounding gives 1933.07 proration; rounding the sum would give 1933.06.
        List<Expected> expected = List.of(
                new Expected("UPDATE", "1727.42", "57750.00", "59477.42", 2),
                new Expected("ADD", "137.10", "4250.00", "4387.10", 1),
                new Expected("ADD", "68.55", "2125.00", "2193.55", 1),
                new Expected("REMOVE", "0.00", "0.00", "0.00", 1));
        assertThat(outputs.get("lines")).hasSize(expected.size());

        BigDecimal rebuiltQuote = BigDecimal.ZERO;
        BigDecimal recordedLines = BigDecimal.ZERO;
        for (int i = 0; i < expected.size(); i++) {
            Expected want = expected.get(i);
            JsonNode line = outputs.get("lines").get(i);
            String label = "line " + (i + 1) + " " + want.action();
            assertThat(line.get("action").asText()).as(label).isEqualTo(want.action());

            BigDecimal proration = BigDecimal.ZERO;
            JsonNode partial = line.get("initialProration");
            if (!partial.isNull()) {
                long days = inclusiveDays(partial, "startDate", "endDate");
                long billingDays = inclusiveDays(partial, "billingPeriodStart", "billingPeriodEnd");
                assertThat(days).as(label + " prorated days").isEqualTo(17);
                assertThat(billingDays).as(label + " billing days").isEqualTo(31);
                BigDecimal monthly = money(partial, "netUnitPrice")
                        .multiply(BigDecimal.valueOf(partial.get("quantity").asInt()))
                        .setScale(2, RoundingMode.HALF_UP);
                assertThat(money(partial, "netMonthly")).as(label + " netMonthly").isEqualByComparingTo(monthly);
                proration = monthly.multiply(BigDecimal.valueOf(days))
                        .divide(BigDecimal.valueOf(billingDays), 2, RoundingMode.HALF_UP);
                assertThat(money(partial, "periodAmount")).as(label + " proration").isEqualByComparingTo(proration);
            }

            BigDecimal periods = BigDecimal.ZERO;
            int months = 0;
            for (JsonNode period : line.get("periods")) {
                assertThat(period.get("startMonth").asInt()).as(label + " contiguous periods").isEqualTo(months + 1);
                BigDecimal monthly = money(period, "unitPrice")
                        .multiply(BigDecimal.valueOf(period.get("quantity").asInt()))
                        .setScale(2, RoundingMode.HALF_UP);
                periods = periods.add(monthly.multiply(BigDecimal.valueOf(period.get("months").asInt())));
                months += period.get("months").asInt();
            }
            BigDecimal rebuilt = proration.add(periods);
            BigDecimal recorded = money(line, "tcv");

            assertThat(proration).as(label + " expected proration").isEqualByComparingTo(want.proration());
            assertThat(periods).as(label + " expected periods").isEqualByComparingTo(want.periods());
            assertThat(rebuilt).as(label + " proration + periods vs recorded TCV").isEqualByComparingTo(recorded);
            assertThat(recorded).as(label + " recorded TCV").isEqualByComparingTo(want.tcv());
            assertThat(line.get("periodCount").asInt()).as(label + " periodCount")
                    .isEqualTo(line.get("periods").size())
                    .isEqualTo(want.periodCount());
            // Periods cover every whole month from 1 August 2028 to the co-term end.
            assertThat(months).as(label + " months covered")
                    .isEqualTo((int) ChronoUnit.MONTHS.between(LocalDate.of(2028, 8, 1), endDate.plusDays(1)));

            rebuiltQuote = rebuiltQuote.add(rebuilt);
            recordedLines = recordedLines.add(recorded);
            System.out.println("P01 " + label + " proration=" + proration.toPlainString()
                    + " periods=" + periods.toPlainString() + " rebuilt=" + rebuilt.toPlainString()
                    + " recorded=" + recorded.toPlainString());
        }

        BigDecimal quoteTcv = money(outputs, "tcv");
        assertThat(rebuiltQuote).as("rebuilt lines vs recorded quote TCV").isEqualByComparingTo(quoteTcv);
        assertThat(recordedLines).as("recorded lines vs recorded quote TCV").isEqualByComparingTo(quoteTcv);
        assertThat(quoteTcv).isEqualByComparingTo("66058.07");

        BigDecimal rebuiltTotal = rebuiltQuote;
        transactions.executeWithoutResult(_ -> {
            Quote reloaded = quotes.findByIdAndDeletedFalse(authored.getId()).orElseThrow();
            var persisted = lineItems.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(reloaded.getId());
            assertThat(continuations.validate(reloaded, persisted).tcv()).isEqualByComparingTo(quoteTcv);
            System.out.println("P01 quoteTcv=" + quoteTcv.toPlainString() + " rebuilt=" + rebuiltTotal.toPlainString()
                    + " quotes.tcv column=" + reloaded.getTcv());
        });
    }

    private static BigDecimal money(JsonNode node, String field) {
        // Money is stored as a JSON string or number; asText() is exact for both under USE_BIG_DECIMAL_FOR_FLOATS.
        return new BigDecimal(node.get(field).asText());
    }

    private static long inclusiveDays(JsonNode node, String from, String to) {
        return ChronoUnit.DAYS.between(
                LocalDate.parse(node.get(from).asText()), LocalDate.parse(node.get(to).asText())) + 1;
    }

    private static ContinuationLineItemRequest add(String name, int quantity) {
        return ContinuationLineItemRequest.builder()
                .action(ContinuationLineItemRequest.Action.ADD)
                .productExternalId("addon-pg-sku")
                .productName(name)
                .lineItemType("SAAS_SEAT_NAMED")
                .productType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .quantity(quantity)
                .unitPrice(new BigDecimal("25.00"))
                .build();
    }

    /** Three yearly rate periods per line: core 40/45/50 x 50 seats, support 20 x 10. */
    private static SubscriptionScheduleView schedule() {
        return SubscriptionScheduleView.builder()
                .subscriptionNumber(SUBSCRIPTION)
                .customerId("cust-pg")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2029, 12, 31))
                .commercialRevision(7L)
                .lines(List.of(
                        source("pg-source-1", "product-core", 50, 40, 5),
                        source("pg-source-2", "product-support", 10, 20, 0)))
                .build();
    }

    private static SubscriptionScheduleView.Line source(String uuid, String product, int quantity,
                                                        int firstPrice, int yearlyStep) {
        List<SubscriptionScheduleView.Period> periods = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int price = firstPrice + i * yearlyStep;
            periods.add(SubscriptionScheduleView.Period.builder()
                    .sequence(i + 1).startMonth(i * 12 + 1).months(12).quantity(quantity)
                    .startDate(LocalDate.of(2027 + i, 1, 1)).endDate(LocalDate.of(2027 + i, 12, 31))
                    .netUnitPrice(BigDecimal.valueOf(price))
                    .netMonthly(BigDecimal.valueOf((long) price * quantity))
                    .periodAmount(BigDecimal.valueOf(12L * price * quantity))
                    .build());
        }
        return SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid(uuid)
                .productExternalId(product)
                .productName(product)
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(periods)
                .build();
    }
}
