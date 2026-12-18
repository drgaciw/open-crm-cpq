package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.customer.Customer;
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DRG-433: PriceLines over HTTP against PostgreSQL: pricing audit, outbox row and the BC-20 chain. */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = PriceLinesApiIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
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
class PriceLinesApiIntegrationTest {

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
            "com.opencrm.pricing.cost"},
            excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test.*"))
    @EntityScan(basePackages = {"com.opencrm.pricing", "com.opencrm.common"})
    @EnableJpaRepositories(basePackages = {"com.opencrm.pricing", "com.opencrm.common.event"})
    @Import({PriceLinesController.class, PriceLinesService.class, PriceLinesTransaction.class,
            OutboxEventPublisher.class, PricingClockConfig.class, com.opencrm.pricing.contracted.ContractedPriceService.class,
            GlobalExceptionHandler.class})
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
            // the real engine, so the seeded rules run as they do in the service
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
    private OutboxEventRepository outbox;
    @Autowired
    private PricingAuditLogRepository pricingAudit;
    @Autowired
    private AuditTrailService auditTrail;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private com.opencrm.pricing.contracted.ContractedPriceService contractedPrices;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void pricesLinesAndWritesTheEventAndTraceTogether() throws Exception {
        customers.save(Customer.builder().externalId("CUST-433").name("Lines Corp")
                .region(CustomerRegion.values()[0]).churnScore(10).build());

        HttpResponse<String> response = send("USD");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode data = json.readTree(response.body()).get("data");
        assertThat(data.get("lines").get(0).get("finalPrice").get("amount").decimalValue())
                .isEqualByComparingTo("300");
        String pricingId = data.get("pricingId").asText();

        assertThat(outbox.findAll()).filteredOn(event -> KafkaTopics.LINES_PRICED.equals(event.getTopic()))
                .extracting(outboxEvent -> outboxEvent.getAggregateId()).containsExactly(pricingId);
        assertThat(jdbc.queryForList(
                "select details from pricing.audit_entries where aggregate_type = 'PricedLines' and aggregate_id = ?",
                String.class, pricingId))
                .singleElement().satisfies(details ->
                        assertThat(json.readTree(details).get("lines").get(0).get("steps")).isNotEmpty());
        assertThat(pricingAudit.count()).isEqualTo(1);

        assertThat(send("EUR").statusCode()).isEqualTo(422);
        assertThat(pricingAudit.count()).isEqualTo(1);

        // concurrent callers share one chain: each either records everything or nothing, and the chain stays whole
        List<CompletableFuture<Integer>> calls = IntStream.range(0, 6)
                .mapToObj(_ -> CompletableFuture.supplyAsync(() -> status("USD"))).toList();
        List<Integer> statuses = calls.stream().map(completableFuture -> completableFuture.join()).toList();
        assertThat(statuses).allMatch(status -> status == 200 || status == 409).contains(200);
        long recorded = 1 + statuses.stream().filter(status -> status == 200).count();
        assertThat(pricingAudit.count()).isEqualTo(recorded);
        assertThat(jdbc.queryForObject("select count(*) from pricing.audit_entries", Long.class)).isEqualTo(recorded);
        assertThat(outbox.findAll()).filteredOn(event -> KafkaTopics.LINES_PRICED.equals(event.getTopic()))
                .hasSize((int) recorded);
        assertThat(auditTrail.verifyChainIntegrity().intact()).isTrue();

        // DRG-436: once a contracted price is recorded, the same request is priced from it, end to end on the database
        contractedPrices.record(new com.opencrm.pricing.contracted.RecordContractedPriceRequest("CUST-433", "P1",
                "USD", new BigDecimal("80"), java.time.LocalDate.of(2026, 1, 1), null, null));
        HttpResponse<String> negotiated = send("USD");
        assertThat(negotiated.statusCode()).as(negotiated.body()).isEqualTo(200);
        JsonNode line = json.readTree(negotiated.body()).get("data").get("lines").get(0);
        assertThat(line.get("finalPrice").get("amount").decimalValue()).isEqualByComparingTo("240");
        assertThat(line.get("steps").findValuesAsText("description")).contains("Contracted price");

        assertThatThrownBy(() -> jdbc.update("delete from pricing.audit_entries"))
                .hasMessageContaining("append-only");
    }

    private int status(String currency) {
        try {
            return send(currency).statusCode();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private HttpResponse<String> send(String currency) throws Exception {
        String body = """
                {"configurationHash":"%s","customerExternalId":"CUST-433","currency":"%s","durationInMonths":12,
                 "pricingDate":"2026-12-01","region":"NA","lines":[{"productExternalId":"P1","quantity":3}]}
                """.formatted("f".repeat(64), currency);
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/pricing/price-lines"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
