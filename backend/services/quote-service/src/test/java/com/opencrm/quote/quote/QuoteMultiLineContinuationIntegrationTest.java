package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * DRG-536 PostgreSQL 16 integration proof for multi-line continuation authoring, DB persistence
 * ({@code quote.quotes}, {@code quote.quote_line_items}, {@code quote.quote_ramp_steps}),
 * reload validation, duplicate-source refusal, and tampered-line rejection.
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
@DisplayName("DRG-536 Multi-line continuation PostgreSQL 16 integration")
class QuoteMultiLineContinuationIntegrationTest {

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

    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        reset(schedules);
        when(schedules.byNumber("SUB-PG-MULTI")).thenReturn(twoSourceSchedule());
    }

    @Test
    void persistsAndReloadValidatesMultiLineUpdateAndDuplicateSkuAddLines() {
        QuoteContinuationRequest request = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-PG-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-pg")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(70)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-pg-sku")
                                .productName("Analytics Pack A")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(10)
                                .unitPrice(new BigDecimal("25.00"))
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .action(ContinuationLineItemRequest.Action.ADD)
                                .productExternalId("addon-pg-sku")
                                .productName("Analytics Pack B")
                                .lineItemType("SAAS_SEAT_NAMED")
                                .productType("SAAS_SEAT_NAMED")
                                .billingFrequency("MONTHLY")
                                .quantity(5)
                                .unitPrice(new BigDecimal("25.00"))
                                .build()))
                .build();

        QuoteDto authored = continuations.author(request);
        assertThat(authored.getId()).isNotNull();

        transactions.executeWithoutResult(_ -> {
            Quote reloaded = quotes.findByIdAndDeletedFalse(authored.getId()).orElseThrow();
            List<QuoteLineItem> persistedLines = lineItems.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(reloaded.getId());
            assertThat(persistedLines).hasSize(3);
            assertThat(persistedLines).extracting(line -> line.getLineNumber()).containsExactly(1, 2, 3);
            assertThat(persistedLines).extracting(line -> line.getSourceSubscriptionLineUuid())
                    .containsExactly("pg-source-1", null, null);
            assertThat(persistedLines).extracting(line -> line.getProductExternalId())
                    .containsExactly("product-core", "addon-pg-sku", "addon-pg-sku");

            QuoteContinuationPolicy.Plan validated = continuations.validate(reloaded, persistedLines);
            assertThat(validated.tcv()).isEqualByComparingTo("67650.00");

            // Tampering with persisted ADD line quantity fails validation
            persistedLines.get(1).setQuantity(999);
            assertThatThrownBy(() -> continuations.validate(reloaded, persistedLines))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", "SUBSCRIPTION_CONTINUATION_INVALID");
        });

        Map<String, Object> audit = jdbc.queryForMap("""
                SELECT quote_id, quote_number, decision_kind, decided_by, policy_id, operation, mode,
                       subscription_id, event_id, inputs_json, outputs_json
                FROM quote.commercial_decision_audit
                WHERE quote_id = ?
                """, authored.getId());
        assertThat(audit.get("decision_kind")).isEqualTo(QuoteContinuationService.MULTI_LINE_CONTINUATION_DRAFT);
        assertThat(audit.get("decided_by")).isEqualTo("service:quote-service");
        assertThat(audit.get("policy_id")).isEqualTo(QuoteContinuationService.POLICY_ID);
        assertThat(audit.get("operation")).isEqualTo("AMENDMENT");
        assertThat(audit.get("mode")).isEqualTo(QuoteContinuationService.MULTI_LINE_CONTINUATION);
        assertThat(audit.get("subscription_id")).isEqualTo("SUB-PG-MULTI");
        assertThat(audit.get("event_id")).isNull();

        try {
            JsonNode inputs = json.readTree(audit.get("inputs_json").toString());
            assertThat(inputs.get("targetSubscriptionNumber").asText()).isEqualTo("SUB-PG-MULTI");
            assertThat(inputs.get("observedRevision").asLong()).isEqualTo(7L);
            assertThat(inputs.get("operation").asText()).isEqualTo("AMENDMENT");
            assertThat(inputs.get("lines")).hasSize(3);
            assertThat(inputs.get("lines").get(0).get("action").asText()).isEqualTo("UPDATE");
            assertThat(inputs.get("lines").get(1).get("productExternalId").asText()).isEqualTo("addon-pg-sku");

            JsonNode outputs = json.readTree(audit.get("outputs_json").toString());
            assertThat(outputs.get("quoteId").asLong()).isEqualTo(authored.getId());
            assertThat(outputs.get("lineCount").asInt()).isEqualTo(3);
            assertThat(new BigDecimal(outputs.get("tcv").asText())).isEqualByComparingTo("67650.00");
            assertThat(outputs.get("lines")).hasSize(3);
            assertThat(outputs.get("lines").get(0).get("lineNumber").asInt()).isEqualTo(1);
            assertThat(outputs.get("lines").get(1).get("action").asText()).isEqualTo("ADD");
            assertThat(outputs.get("lines").get(2).get("quantity").asInt()).isEqualTo(5);
        } catch (Exception ex) {
            throw new AssertionError("Failed to parse multi-line commercial_decision_audit JSON", ex);
        }
    }

    @Test
    void persistsRemoveLineSatisfyingPositiveQuantityCheckAndRejectsDuplicateSource() {
        QuoteContinuationRequest withRemove = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-PG-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-pg")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(40)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-2")
                                .action(ContinuationLineItemRequest.Action.REMOVE)
                                .build()))
                .build();

        QuoteDto authored = continuations.author(withRemove);
        transactions.executeWithoutResult(_ -> {
            Quote reloaded = quotes.findByIdAndDeletedFalse(authored.getId()).orElseThrow();
            List<QuoteLineItem> persistedLines = lineItems.findByQuoteIdAndDeletedFalseOrderBySortOrderAsc(reloaded.getId());
            assertThat(persistedLines).hasSize(2);
            assertThat(persistedLines.get(1).getQuantity()).isPositive();
            assertThat(continuations.validate(reloaded, persistedLines).tcv()).isEqualByComparingTo("34800.00");
        });

        Map<String, Object> removeAudit = jdbc.queryForMap("""
                SELECT decision_kind, policy_id, operation, mode, subscription_id, inputs_json, outputs_json
                FROM quote.commercial_decision_audit
                WHERE quote_id = ?
                """, authored.getId());
        assertThat(removeAudit.get("decision_kind")).isEqualTo(QuoteContinuationService.MULTI_LINE_CONTINUATION_DRAFT);
        assertThat(removeAudit.get("policy_id")).isEqualTo(QuoteContinuationService.POLICY_ID);
        assertThat(removeAudit.get("operation")).isEqualTo("AMENDMENT");
        assertThat(removeAudit.get("subscription_id")).isEqualTo("SUB-PG-MULTI");
        try {
            JsonNode inputs = json.readTree(removeAudit.get("inputs_json").toString());
            assertThat(inputs.get("lines")).hasSize(2);
            assertThat(inputs.get("lines").get(1).get("action").asText()).isEqualTo("REMOVE");
            assertThat(inputs.get("lines").get(1).get("sourceSubscriptionLineUuid").asText()).isEqualTo("pg-source-2");
            JsonNode outputs = json.readTree(removeAudit.get("outputs_json").toString());
            assertThat(outputs.get("lineCount").asInt()).isEqualTo(2);
            assertThat(new BigDecimal(outputs.get("tcv").asText())).isEqualByComparingTo("34800.00");
            assertThat(outputs.get("lines").get(1).get("action").asText()).isEqualTo("REMOVE");
        } catch (Exception ex) {
            throw new AssertionError("Failed to parse REMOVE commercial_decision_audit JSON", ex);
        }

        QuoteContinuationRequest duplicate = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.AMENDMENT)
                .targetSubscriptionNumber("SUB-PG-MULTI")
                .observedRevision(7L)
                .customerExternalId("cust-pg")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 1))
                .lines(List.of(
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(40)
                                .build(),
                        ContinuationLineItemRequest.builder()
                                .sourceSubscriptionLineUuid("pg-source-1")
                                .action(ContinuationLineItemRequest.Action.UPDATE)
                                .quantity(50)
                                .build()))
                .build();
        assertThatThrownBy(() -> continuations.author(duplicate))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", "SUBSCRIPTION_CONTINUATION_INVALID");
    }

    @Test
    void persistsCommercialDecisionAuditForSingleLineContinuationOnPostgres() throws Exception {
        QuoteContinuationRequest single = QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.EXPANSION)
                .targetSubscriptionNumber("SUB-PG-MULTI")
                .sourceSubscriptionLineUuid("pg-source-1")
                .observedRevision(7L)
                .customerExternalId("cust-pg")
                .currency("USD")
                .effectiveDate(LocalDate.of(2028, 7, 15))
                .quantity(25)
                .build();

        QuoteDto authored = continuations.author(single);
        assertThat(authored.getId()).isNotNull();

        Map<String, Object> audit = jdbc.queryForMap("""
                SELECT quote_id, quote_number, decision_kind, decided_by, policy_id, operation, mode,
                       subscription_id, event_id, inputs_json, outputs_json
                FROM quote.commercial_decision_audit
                WHERE quote_id = ?
                """, authored.getId());
        assertThat(audit.get("quote_number")).isEqualTo(authored.getQuoteNumber());
        assertThat(audit.get("decision_kind")).isEqualTo(QuoteContinuationService.CONTINUATION_DRAFT);
        assertThat(audit.get("decided_by")).isEqualTo("service:quote-service");
        assertThat(audit.get("policy_id")).isEqualTo(QuoteContinuationService.POLICY_ID);
        assertThat(audit.get("operation")).isEqualTo("EXPANSION");
        assertThat(audit.get("mode")).isEqualTo(QuoteContinuationService.SINGLE_LINE_CONTINUATION);
        assertThat(audit.get("subscription_id")).isEqualTo("SUB-PG-MULTI");
        assertThat(audit.get("event_id")).isNull();

        JsonNode inputs = json.readTree(audit.get("inputs_json").toString());
        assertThat(inputs.get("targetSubscriptionNumber").asText()).isEqualTo("SUB-PG-MULTI");
        assertThat(inputs.get("sourceSubscriptionLineUuid").asText()).isEqualTo("pg-source-1");
        assertThat(inputs.get("quantity").asInt()).isEqualTo(25);
        assertThat(inputs.get("effectiveDate").asText()).isEqualTo("2028-07-15");

        JsonNode outputs = json.readTree(audit.get("outputs_json").toString());
        assertThat(outputs.get("quoteId").asLong()).isEqualTo(authored.getId());
        assertThat(outputs.get("dealType").asText()).isEqualTo("EXPANSION");
        assertThat(outputs.get("status").asText()).isEqualTo("DRAFT");
        assertThat(outputs.get("startDate").asText()).isEqualTo("2028-08-01");
        assertThat(outputs.get("endDate").asText()).isEqualTo("2029-12-31");
        assertThat(outputs.get("termMonths").asInt()).isEqualTo(17);
        assertThat(outputs.get("initialProration").isObject()).isTrue();
        assertThat(outputs.get("periods").isArray()).isTrue();
        assertThat(outputs.get("periods")).hasSize(2);
    }

    private static SubscriptionScheduleView twoSourceSchedule() {
        var line1 = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("pg-source-1")
                .productExternalId("product-core")
                .productName("Core Seats")
                .provenance("ACCEPTED_PRICED")
                .productType("SAAS_SEAT_NAMED")
                .lineItemType("SAAS_SEAT_NAMED")
                .billingFrequency("MONTHLY")
                .periods(new ArrayList<>())
                .build();
        var line2 = SubscriptionScheduleView.Line.builder()
                .acceptedLineUuid("pg-source-2")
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
                .subscriptionNumber("SUB-PG-MULTI")
                .customerId("cust-pg")
                .currencyCode("USD")
                .status("ACTIVE")
                .startDate(LocalDate.of(2027, 1, 1))
                .endDate(LocalDate.of(2029, 12, 31))
                .commercialRevision(7L)
                .lines(List.of(line1, line2))
                .build();
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EnableJpaAuditing
    @EntityScan(basePackages = "com.opencrm.quote")
    @EnableJpaRepositories(basePackages = "com.opencrm.quote")
    static class App {
        @Bean
        SubscriptionScheduleClient subscriptionScheduleClient() {
            return mock(SubscriptionScheduleClient.class);
        }

        @Bean
        QuoteNumberGenerator quoteNumberGenerator(JdbcTemplate jdbc) {
            return new QuoteNumberGenerator(jdbc);
        }

        @Bean
        RampPricingProperties rampPricingProperties() {
            RampPricingProperties props = new RampPricingProperties();
            props.setEnabled(true);
            return props;
        }

        @Bean
        QuoteContinuationService quoteContinuationService(
                SubscriptionScheduleClient schedules,
                QuoteRepository quotes,
                QuoteLineItemRepository lines,
                QuoteNumberGenerator numbers,
                RampPricingProperties properties,
                JdbcTemplate jdbc) {
            return new QuoteContinuationService(
                    schedules, quotes, lines, numbers,
                    Mappers.getMapper(QuoteMapper.class),
                    properties,
                    new RampScheduleAttacher(properties, new RampScheduleValidator(), new RampEscalatorExpander()),
                    new ObjectMapper().findAndRegisterModules(),
                    jdbc,
                    new CurrentActor("service:quote-service", false),
                    mock(RestClient.class));
        }
    }
}
