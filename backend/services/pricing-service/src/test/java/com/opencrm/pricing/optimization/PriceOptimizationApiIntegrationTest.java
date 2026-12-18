package com.opencrm.pricing.optimization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.guidance.GuidanceBandRecordRequest;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.ramp.RampPricingProperties;
import com.opencrm.pricing.ramp.migration.MigrationWindowProperties;
import com.opencrm.rules.drools.DroolsRuleCompiler;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.drools.DroolsSessionFactory;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DRG-440 over HTTP against PostgreSQL: real band, cost basis, seeded rules and BC-20 chain. */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = PriceOptimizationApiIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.profiles.active=test",
                "server.address=127.0.0.1",
                "opencrm.security.mode=dev",
                "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false",
                "spring.kafka.listener.auto-startup=false",
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.datasource.hikari.maximum-pool-size=8",
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
class PriceOptimizationApiIntegrationTest {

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
    @EnableJpaAuditing
    @EnableConfigurationProperties({MigrationWindowProperties.class, RampPricingProperties.class})
    // execution (not pooling) is what this slice scans. QuantityPoolingConfiguration lives there
    // so the required QuantityPooling bean is registered with pooling left off.
    @ComponentScan(basePackages = {"com.opencrm.pricing.execution", "com.opencrm.pricing.managed",
            "com.opencrm.pricing.cost",
            "com.opencrm.pricing.guidance"},
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test.*"))
    @EntityScan(basePackages = {"com.opencrm.pricing", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.pricing", "com.opencrm.common.event"})
    @Import({PriceOptimizationController.class, PriceOptimizationService.class,
            OutboxEventPublisher.class, PricingClockConfig.class,
            com.opencrm.pricing.contracted.ContractedPriceService.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        ObjectMapper pricingObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        CurrencyRounding currencyRounding() {
            return new CurrencyRounding(RoundingMode.HALF_UP);
        }

        @Bean
        DroolsRulesEngine droolsRulesEngine() {
            return new DroolsRulesEngine(new DroolsSessionFactory(new DroolsRuleCompiler()));
        }

        @Bean
        PriceBookResolutionClient priceBookResolutionClient() {
            PriceBookResolutionClient client = mock(PriceBookResolutionClient.class);
            when(client.resolveBatch(any(), any())).thenReturn(ResolveBatchResponse.builder().priceBookId(1L)
                    .priceBookCurrency("USD").entries(Map.of("P1", ProductEntryResolveDto.builder()
                            .entryMatched(true).listPrice(new BigDecimal("100")).currency("USD").build())).build());
            return client;
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private CustomerRepository customers;
    @Autowired
    private GuidanceBandService bands;
    @Autowired
    private OutboxEventRepository outbox;
    @Autowired
    private PricingAuditLogRepository pricingAudit;
    @Autowired
    private AuditTrailService auditTrail;
    @Autowired
    private JdbcTemplate jdbc;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void advisesFromTheStoredBandAndCostAndRecordsOnlyTheAdvice() throws Exception {
        customers.save(Customer.builder().externalId("CUST-440").name("Advice Corp")
                .segment(CustomerSegment.ENTERPRISE).region(CustomerRegion.values()[0]).churnScore(10).build());
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        bands.recordBand(GuidanceBandRecordRequest.builder().segment(CustomerSegment.ENTERPRISE)
                .productExternalId("P1").floorPct(new BigDecimal("0.20")).targetPct(new BigDecimal("0.50"))
                .ceilingPct(new BigDecimal("0.70")).effectiveFrom(LocalDate.of(2026, 1, 1))
                .bandSetVersion("2026-H2").build());
        jdbc.update("insert into pricing.cost_basis_imports (ingested_by, ingested_at, content_sha256, rows_received,"
                + " rows_accepted, rows_inserted, rows_unchanged, rows_superseded, rows_rejected,"
                + " rows_unit_unchecked) values ('test', now(), ?, 1, 1, 1, 0, 0, 0, 0)", "a".repeat(64));
        jdbc.update("insert into pricing.cost_basis_rows (import_id, product_external_id, component, billing_unit,"
                + " unit_cost, currency, effective_from, version, approved_by, ingested_at, ingested_by)"
                + " select max(id), 'P1', 'DIRECT', 'SEAT', 40, 'USD', ?, 1, 'finance', now(), 'test'"
                + " from pricing.cost_basis_imports", java.sql.Date.valueOf(today.minusMonths(1)));

        HttpResponse<String> response = send(body(today, ""));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode data = json.readTree(response.body()).get("data");
        assertThat(data.get("advisory").asBoolean()).isTrue();
        JsonNode recommendation = data.get("lines").get(0).get("recommendation");
        assertThat(recommendation.get("element").get("advisory").asBoolean()).isTrue();
        assertThat(recommendation.get("element").get("runningUnitPrice").decimalValue()).isEqualByComparingTo("80");
        assertThat(recommendation.get("trace").get("modelVersion").asText()).isEqualTo("target-margin-v1");
        assertThat(recommendation.get("trace").get("matchedScope").asText()).isEqualTo("PRODUCT");
        assertThat(data.get("lines").get(0).get("currentUnitPrice").decimalValue()).isEqualByComparingTo("100");

        String id = data.get("recommendationId").asText();
        assertThat(jdbc.queryForList("select details from pricing.audit_entries"
                + " where aggregate_type = 'PriceRecommendation' and aggregate_id = ?", String.class, id))
                .singleElement().satisfies(details -> assertThat(json.readTree(details).get("lines").get(0)
                        .get("recommendation").get("trace").get("modelVersion").asText())
                        .isEqualTo("target-margin-v1"));
        assertThat(auditTrail.verifyChainIntegrity().intact()).isTrue();
        assertThat(pricingAudit.count()).isZero();
        assertThat(outbox.count()).as("advice publishes no event").isZero();

        // a ramp schedule or a client price is refused, not silently priced flat
        assertThat(send(body(today, ",\"schedule\":[]")).statusCode()).isEqualTo(400);
        assertThat(send(body(today, ",\"listPriceOverride\":1")).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("select count(*) from pricing.audit_entries", Long.class)).isEqualTo(1);

        // a coerced date or a truncated whole number is refused before anything is priced or audited
        String valid = body(today, "");
        String date = "\"" + today + "\"";
        SoftAssertions softly = new SoftAssertions();
        for (String bad : List.of(
                valid.replace(date, "20000"),
                valid.replace(date, "[2026,12,1]"),
                valid.replace(date, "\"" + today + "T23:00:00Z\""),
                valid.replace(date, "\"\""),
                valid.replace(date, "\"  \""),
                valid.replace("\"quantity\":3", "\"quantity\":2.9"),
                valid.replace("\"durationInMonths\":12", "\"durationInMonths\":12.9"))) {
            assertThat(bad).isNotEqualTo(valid);
            HttpResponse<String> refused = send(bad);
            softly.assertThat(refused.statusCode()).as(bad).isEqualTo(400);
            softly.assertThat(json.readTree(refused.body()).path("errorCode").asText()).as(bad)
                    .isEqualTo("MALFORMED_REQUEST");
        }
        softly.assertThat(jdbc.queryForObject("select count(*) from pricing.audit_entries", Long.class))
                .as("audit entries after refused bodies").isEqualTo(1);
        softly.assertAll();
    }

    private static String body(LocalDate date, String extraLineField) {
        return """
                {"customerExternalId":"CUST-440","currency":"USD","durationInMonths":12,"pricingDate":"%s",
                 "region":"NA","lines":[{"productExternalId":"P1","quantity":3%s}]}
                """.formatted(date, extraLineField);
    }

    private HttpResponse<String> send(String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/pricing/optimize"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
