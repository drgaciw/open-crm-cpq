package com.opencrm.pricing.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.TraceStatus;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRulesEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * DRG-311 against PostgreSQL: V18 applies over every earlier migration, the entity validates against it
 * (ddl-auto=validate), execute stores a gzip trace in {@code calculation_trace}, replay reads it back through JPA and
 * matches without inserting a row, and rows written before V18 still explain. Needs Docker.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = CalculationTraceIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.profiles.active=test",
                "opencrm.security.mode=dev",
                "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false",
                "spring.kafka.listener.auto-startup=false",
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.datasource.hikari.maximum-pool-size=4",
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
@DisplayName("DRG-311 calculation trace on PostgreSQL")
class CalculationTraceIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=pricing");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = PricingAuditLog.class)
    @EnableJpaRepositories(basePackageClasses = PricingAuditLogRepository.class)
    static class App {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String HASH = "9".repeat(64);
    private static final Instant PRICED_AT = Instant.parse("2026-06-01T08:00:00Z");

    @Autowired
    private PricingAuditLogRepository audits;
    @Autowired
    private JdbcTemplate jdbc;

    private PricingExecutionService service;
    private final ResolveBatchResponse[] book = new ResolveBatchResponse[1];

    @BeforeEach
    void service() {
        CustomerRepository customers = mock(CustomerRepository.class);
        when(customers.findByExternalIdAndDeletedFalse("C-IT"))
                .thenReturn(Optional.of(Customer.builder().externalId("C-IT").name("Trace IT").build()));
        PriceBookResolutionClient priceBook = mock(PriceBookResolutionClient.class);
        book[0] = book("40.00");
        when(priceBook.resolveBatch(any(), any())).thenAnswer(_ -> book[0]);
        service = new PricingExecutionService(customers, mock(PricingProductRepository.class),
                mock(RuleSetRepository.class), mock(RuleRepository.class), priceBook, audits,
                new PricingContextValidator(), new MetricsCalculator(), MAPPER, mock(DroolsRulesEngine.class));
        service.setClock(Clock.fixed(PRICED_AT, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("execute stores the gzip trace and its versions in the new columns")
    void executeStoresCompressedTrace() {
        service.execute(context("Q-IT-1"), null, Map.of(), HASH);

        Map<String, Object> row = jdbc.queryForMap("SELECT config_hash, price_book_version, procedure_version, "
                + "trace_status, trace_encoding, trace_uncompressed_bytes, trace_sha256, "
                + "octet_length(calculation_trace) AS stored, encode(substring(calculation_trace from 1 for 2), 'hex') AS magic "
                + "FROM pricing.pricing_audit_log WHERE quote_external_id = 'Q-IT-1'");
        assertThat(row.get("config_hash")).isEqualTo(HASH);
        assertThat((String) row.get("price_book_version")).matches("pricebook:5:sha256:[0-9a-f]{64}");
        assertThat(row.get("procedure_version")).isEqualTo("ruleset:none");
        assertThat(row.get("trace_status")).isEqualTo("CAPTURED");
        assertThat(row.get("trace_encoding")).isEqualTo(CalculationTraceCodec.ENCODING);
        assertThat((String) row.get("trace_sha256")).matches("[0-9a-f]{64}");
        assertThat(row.get("magic")).isEqualTo("1f8b");
        assertThat(((Number) row.get("stored")).intValue())
                .isPositive()
                .isLessThan(((Number) row.get("trace_uncompressed_bytes")).intValue());
    }

    @Test
    @DisplayName("replay reads the trace back through JPA, matches, and inserts no audit row")
    void replayMatchesWithoutWriting() {
        PricingResult live = service.execute(context("Q-IT-2"), null, Map.of(), HASH);
        Long id = jdbc.queryForObject(
                "SELECT id FROM pricing.pricing_audit_log WHERE quote_external_id = 'Q-IT-2'", Long.class);
        long before = audits.count();

        // the price book moved on and so did the clock; replay still uses what was recorded
        book[0] = book("55.00");
        service.setClock(Clock.fixed(PRICED_AT.plus(Duration.ofDays(200)), ZoneOffset.UTC));
        CalculationReplayResult replay = new CalculationReplayService(audits, service, MAPPER).replay(id);

        assertThat(replay.outcome()).as(replay.differences().toString())
                .isEqualTo(CalculationReplayResult.Outcome.MATCH);
        assertThat(replay.configHash()).isEqualTo(HASH);
        assertThat(replay.elementsCompared()).isGreaterThanOrEqualTo(live.getWaterfall().getSteps().size());
        assertThat(audits.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("a row written before V18 still explains, and replay refuses it")
    void legacyRowStillReads() {
        jdbc.update("INSERT INTO pricing.pricing_audit_log (uuid, quote_external_id, customer_external_id, "
                        + "input_snapshot, output_snapshot, waterfall_trace, executed_at) VALUES (?, ?, ?, ?, ?, ?, now())",
                UUID.randomUUID().toString(), "Q-IT-LEGACY", "C-IT", "{}", "{}",
                "{\"steps\":[{\"stepType\":\"NET_PRICE\",\"amount\":12.50}]}");
        Long id = jdbc.queryForObject(
                "SELECT id FROM pricing.pricing_audit_log WHERE quote_external_id = 'Q-IT-LEGACY'", Long.class);

        assertThat(new WaterfallExplainService(audits, MAPPER).explain("Q-IT-LEGACY", id).getSteps().getFirst()
                .getAmount()).isEqualByComparingTo("12.50");
        assertThatThrownBy(() -> new CalculationReplayService(audits, service, MAPPER).replay(id))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getErrorCode()).isEqualTo("TRACE_NOT_CAPTURED"));
    }

    @Test
    @DisplayName("a new row is explained from its compressed trace")
    void newRowExplainsFromTrace() {
        PricingResult live = service.execute(context("Q-IT-3"), null, Map.of(), null);
        Long id = jdbc.queryForObject(
                "SELECT id FROM pricing.pricing_audit_log WHERE quote_external_id = 'Q-IT-3'", Long.class);

        assertThat(new WaterfallExplainService(audits, MAPPER).explain("Q-IT-3", id).getSteps())
                .isEqualTo(live.getWaterfall().getSteps());
        assertThat(audits.findById(id).orElseThrow().getTraceStatus()).isEqualTo(TraceStatus.CAPTURED);
    }

    @Test
    @DisplayName("the schema bounds the stored trace and its status values")
    void schemaGuards() {
        String insert = "INSERT INTO pricing.pricing_audit_log (uuid, input_snapshot, output_snapshot, executed_at, "
                + "calculation_trace, trace_status) VALUES (?, '{}', '{}', now(), ?, ?)";
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID().toString(), new byte[]{1}, "BOGUS"))
                .hasMessageContaining("pricing_audit_log_trace_status_check");
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID().toString(),
                new byte[CalculationTraceCodec.HARD_MAX_COMPRESSED_BYTES + 1], "CAPTURED"))
                .hasMessageContaining("pricing_audit_log_calculation_trace_size_check");
    }

    private static ResolveBatchResponse book(String price) {
        return ResolveBatchResponse.builder().priceBookId(5L).priceBookCurrency("USD")
                .entries(Map.of("SKU-IT", ProductEntryResolveDto.builder().entryMatched(true)
                        .listPrice(new BigDecimal(price)).currency("USD").build()))
                .build();
    }

    private static PricingContext context(String quote) {
        return PricingContext.builder().customerExternalId("C-IT").quoteExternalId(quote).region("NA")
                .currency("USD").durationInMonths(12).pricingDate(LocalDate.of(2026, 6, 1))
                .lineItems(List.of(PricingLineRequest.builder().productExternalId("SKU-IT").quantity(4)
                        .lineItemType("SUBSCRIPTION").build()))
                .build();
    }
}
