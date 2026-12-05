package com.opencrm.pricing.contracted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-436: controller, service, JPA mapping and outbox against PostgreSQL (all migrations, ddl-auto=validate), and
 * the recorded price reaching the waterfall's CONTRACTED_PRICE stage. Each test uses its own customer.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = ContractedPriceApiIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.profiles.active=test",
                "server.address=127.0.0.1",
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
class ContractedPriceApiIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));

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
    @EntityScan(basePackageClasses = {ContractedPrice.class, Customer.class, OutboxEvent.class})
    @EnableJpaRepositories(basePackageClasses = {ContractedPriceRepository.class, CustomerRepository.class,
            OutboxEventRepository.class})
    @Import({ContractedPriceController.class, RecordContractedPriceWebConfiguration.class,
            ContractedPriceService.class, ContractedLineInputsResolver.class,
            WaterfallExecutor.class, OutboxEventPublisher.class, PricingClockConfig.class,
            GlobalExceptionHandler.class})
    static class App {
        @Bean
        ObjectMapper outboxObjectMapper() {
            // as Spring Boot configures it: dates and instants as ISO strings
            return new ObjectMapper().findAndRegisterModules()
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        }
    }

    private static final String BASE = "/api/v1/pricing/contracted-prices";
    private static final String SKU = "SKU-1";

    @LocalServerPort
    private int port;
    @Autowired
    private OutboxEventRepository outbox;
    @Autowired
    private CustomerRepository customers;
    @Autowired
    private ContractedLineInputsResolver resolver;
    @Autowired
    private WaterfallExecutor executor;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void recordsOnceAndWritesOneOutboxEvent() throws Exception {
        customer("ACC-RECORD");

        JsonNode recorded = data(send("POST", BASE, body("ACC-RECORD", "80", "2026-01-01", "2026-06-30")), 201);

        assertThat(recorded.get("id").asText()).isNotBlank();
        assertThat(recorded.get("unitPrice").decimalValue()).isEqualByComparingTo("80");
        assertThat(recorded.get("validFrom").asText()).isEqualTo("2026-01-01");
        assertThat(recorded.get("validTo").asText()).isEqualTo("2026-06-30");
        assertThat(events(recorded.get("id").asText())).singleElement().satisfies(event -> {
            assertThat(event.getAggregateType()).isEqualTo("ContractedPrice");
            assertThat(event.getTopic()).isEqualTo(KafkaTopics.CONTRACTED_PRICE_RECORDED);
            JsonNode payload = json.readTree(event.getPayload());
            assertThat(payload.toString()).contains("ACC-RECORD").contains(SKU)
                    .contains("\"currencyCode\":\"USD\"").contains("\"validFrom\":\"2026-01-01\"")
                    .contains("\"validTo\":\"2026-06-30\"").contains("\"agreementReference\":\"MSA-1\"")
                    .contains(recorded.get("id").asText());
        });
    }

    @Test
    void resolvesByDateIncludingBothWindowEdges() throws Exception {
        customer("ACC-WINDOW");
        data(send("POST", BASE, body("ACC-WINDOW", "80", "2026-01-01", "2026-06-30")), 201);

        for (String inside : List.of("2026-01-01", "2026-03-15", "2026-06-30")) {
            JsonNode found = data(send("GET", resolve("ACC-WINDOW", "USD", inside), null), 200);
            assertThat(found.get("unitPrice").decimalValue()).as(inside).isEqualByComparingTo("80");
        }
        for (String outside : List.of("2025-12-31", "2026-07-01")) {
            assertThat(send("GET", resolve("ACC-WINDOW", "USD", outside), null).statusCode())
                    .as(outside).isEqualTo(404);
        }
        assertThat(send("GET", resolve("ACC-WINDOW", "EUR", "2026-03-15"), null).statusCode()).isEqualTo(404);
    }

    @Test
    void asOfDefaultsToToday() throws Exception {
        customer("ACC-TODAY");
        data(send("POST", BASE, body("ACC-TODAY", "75", "2000-01-01", null)), 201);

        JsonNode found = data(send("GET", resolve("ACC-TODAY", "USD", null), null), 200);

        assertThat(found.get("unitPrice").decimalValue()).isEqualByComparingTo("75");
    }

    @Test
    void rejectsAnOverlappingWindowWithoutAnotherEvent() throws Exception {
        customer("ACC-OVERLAP");
        data(send("POST", BASE, body("ACC-OVERLAP", "80", "2026-01-01", "2026-06-30")), 201);
        long before = outbox.count();

        // sharing the single inclusive end day is already an overlap
        HttpResponse<String> overlap = send("POST", BASE, body("ACC-OVERLAP", "70", "2026-06-30", null));

        assertThat(overlap.statusCode()).as(overlap.body()).isEqualTo(409);
        assertThat(overlap.body()).contains("CONTRACTED_PRICE_OVERLAP");
        assertThat(outbox.count()).isEqualTo(before);
    }

    @Test
    void rejectsBadRequestsWithoutServerErrors() throws Exception {
        customer("ACC-BAD");
        String valid = body("ACC-BAD", "80", "2026-01-01", null);

        assertThat(send("POST", BASE, valid.replace("USD", "usd")).statusCode()).isEqualTo(422);
        assertThat(send("POST", BASE, body("ACC-BAD", "-1", "2026-01-01", null)).statusCode()).isEqualTo(422);
        assertThat(send("POST", BASE, "{}").statusCode()).isEqualTo(422);
        assertThat(send("POST", BASE, valid.replace("2026-01-01", "01/01/2026")).statusCode()).isEqualTo(400);

        for (String rejected : List.of(valid.replace("2026-01-01", "2026-02-30"),
                valid.replace("\"validTo\"", "\"valid_to\""))) {
            HttpResponse<String> response = send("POST", BASE, rejected);
            assertThat(response.statusCode()).as(rejected + " " + response.body()).isEqualTo(400);
        }

        HttpResponse<String> inverted = send("POST", BASE, body("ACC-BAD", "80", "2026-02-01", "2026-01-01"));
        assertThat(inverted.statusCode()).as(inverted.body()).isEqualTo(400);
        assertThat(inverted.body()).contains("INVALID_CONTRACTED_PRICE");

        assertThat(send("POST", BASE, body("ACC-UNKNOWN", "80", "2026-01-01", null)).statusCode()).isEqualTo(404);

        for (String query : List.of(
                resolve("ACC-BAD", "USD", "yesterday"),
                resolve("ACC-BAD", "usd", null),
                resolve("", "USD", null),
                BASE + "/resolve?customerExternalId=ACC-BAD&currency=USD",
                BASE + "/resolve?customerExternalId=ACC-BAD&productExternalId=" + SKU)) {
            HttpResponse<String> response = send("GET", query, null);
            assertThat(response.statusCode()).as(query + " " + response.body()).isEqualTo(400);
            assertThat(response.body()).contains("CONTRACTED_PRICE_QUERY_INVALID");
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            blank-validTo        | "validFrom":"2026-01-01","validTo":""
            spaces-validTo       | "validFrom":"2026-01-01","validTo":"  "
            blank-validFrom      | "validFrom":"","validTo":null
            number-validFrom     | "validFrom":2026,"validTo":null
            number-validTo       | "validFrom":"1960-01-01","validTo":2026
            array-validFrom      | "validFrom":[2026,1,1],"validTo":null
            array-validTo        | "validFrom":"2026-01-01","validTo":[2026,6,30]
            date-time-validFrom  | "validFrom":"2026-01-01T23:00:00Z","validTo":null
            date-time-validTo    | "validFrom":"2026-01-01","validTo":"2026-06-30T23:00:00Z"
            local-date-time      | "validFrom":"2026-01-01","validTo":"2026-06-30T23:00:00"
            padded-validTo       | "validFrom":"2026-01-01","validTo":" 2026-06-30 "
            signed-year-validTo  | "validFrom":"2026-01-01","validTo":"+12026-06-30"
            object-validTo       | "validFrom":"2026-01-01","validTo":{}
            boolean-validTo      | "validFrom":"2026-01-01","validTo":false
            duplicate-null-last  | "validFrom":"2026-01-01","validTo":"2026-06-30","validTo":null
            duplicate-two-dates  | "validFrom":"2026-01-01","validTo":"2026-06-30","validTo":"2030-01-01"
            duplicate-validFrom  | "validFrom":"2026-01-01","validFrom":"2000-01-01","validTo":null
            """)
    void rejectsAnythingButAPlainIsoDateAndStoresNothing(String name, String dates) throws Exception {
        String account = "ACC-STRICT-" + name;
        customer(account);
        long before = outbox.count();

        HttpResponse<String> response = send("POST", BASE, bodyWithDates(account, dates));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.body()).contains("MALFORMED_REQUEST");
        assertThat(outbox.count()).isEqualTo(before);
        for (String asOf : List.of("1975-01-01", "2026-03-15", "2099-01-01")) {
            assertThat(send("GET", resolve(account, "USD", asOf), null).statusCode()).as(asOf).isEqualTo(404);
        }
    }

    @Test
    void anOmittedValidToRecordsAnOpenEndedPrice() throws Exception {
        customer("ACC-OMITTED");

        JsonNode recorded = data(send("POST", BASE, bodyWithDates("ACC-OMITTED", "\"validFrom\":\"2026-01-01\"")), 201);

        assertThat(recorded.path("validTo").asText("")).isIn("", "null");
        data(send("GET", resolve("ACC-OMITTED", "USD", "2099-01-01"), null), 200);
    }

    @Test
    void aRecordedPriceReplacesListInTheWaterfallOnlyInsideItsWindow() throws Exception {
        customer("ACC-CHAIN");
        data(send("POST", BASE, body("ACC-CHAIN", "80", "2026-01-01", "2026-06-30")), 201);

        WaterfallExecution inside = price("ACC-CHAIN", LocalDate.of(2026, 6, 30));
        assertThat(inside.netUnitPrice()).isEqualByComparingTo("80");
        assertThat(inside.netLinePrice()).isEqualByComparingTo("800");
        assertThat(inside.elements()).extracting(PriceElement::stage)
                .containsExactly(ProcedureStageType.LIST_PRICE, ProcedureStageType.CONTRACTED_PRICE);

        WaterfallExecution outside = price("ACC-CHAIN", LocalDate.of(2026, 7, 1));
        assertThat(outside.netUnitPrice()).isEqualByComparingTo("100");
        assertThat(outside.elements()).extracting(PriceElement::stage)
                .containsExactly(ProcedureStageType.LIST_PRICE);
    }

    private WaterfallExecution price(String customerExternalId, LocalDate asOf) {
        LineInputs base = new LineInputs(SKU, 10, new BigDecimal("100"), null, null, null, null, null);
        return executor.execute(new ProcedureDefinition("standard", 1,
                        List.of(ProcedureStageType.LIST_PRICE, ProcedureStageType.CONTRACTED_PRICE)),
                resolver.resolve(base, customerExternalId, "USD", asOf));
    }

    private void customer(String externalId) {
        customers.save(Customer.builder().externalId(externalId).name(externalId).build());
    }

    private List<OutboxEvent> events(String aggregateId) {
        return outbox.findAll().stream()
                .filter(event -> aggregateId.equals(event.getAggregateId()))
                .toList();
    }

    private static String body(String customer, String unitPrice, String validFrom, String validTo) {
        return """
                {"customerExternalId":"%s","productExternalId":"%s","currency":"USD","unitPrice":%s,
                 "validFrom":"%s","validTo":%s,"agreementReference":"MSA-1"}
                """.formatted(customer, SKU, unitPrice, validFrom, validTo == null ? "null" : "\"" + validTo + "\"");
    }

    private static String bodyWithDates(String customer, String dates) {
        return """
                {"customerExternalId":"%s","productExternalId":"%s","currency":"USD","unitPrice":80,%s}
                """.formatted(customer, SKU, dates);
    }

    private static String resolve(String customer, String currency, String asOf) {
        return BASE + "/resolve?customerExternalId=" + customer + "&productExternalId=" + SKU + "&currency=" + currency
                + (asOf == null ? "" : "&asOf=" + asOf);
    }

    private HttpResponse<String> send(String method, String path, String payload) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.noBody();
        if (payload != null) {
            request.header("Content-Type", "application/json");
            publisher = HttpRequest.BodyPublishers.ofString(payload);
        }
        return client.send(request.method(method, publisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response, int status) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).get("data");
    }
}
