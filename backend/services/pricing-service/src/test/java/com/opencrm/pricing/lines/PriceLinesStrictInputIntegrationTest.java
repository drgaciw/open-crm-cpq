package com.opencrm.pricing.lines;

import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** PriceLines reads its dates and counts strictly: nothing coerced is priced or audited. */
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
class PriceLinesStrictInputIntegrationTest {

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

    private static final String CUSTOMER = "CUST-STRICT";
    private static final String VALID_DATE = "\"pricingDate\":\"2026-12-01\"";
    private static final String VALID_MONTHS = "\"durationInMonths\":12";
    private static final String VALID_QUANTITY = "\"quantity\":3";

    @LocalServerPort
    private int port;
    @Autowired
    private CustomerRepository customers;
    @Autowired
    private OutboxEventRepository outbox;
    @Autowired
    private PricingAuditLogRepository pricingAudit;
    @Autowired
    private JdbcTemplate jdbc;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void customer() {
        if (customers.findByExternalIdAndDeletedFalse(CUSTOMER).isEmpty()) {
            customers.save(Customer.builder().externalId(CUSTOMER).name(CUSTOMER)
                    .region(CustomerRegion.values()[0]).churnScore(10).build());
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            pricingDate-number            | pricingDate      | 2026
            pricingDate-array             | pricingDate      | [2026,12,1]
            pricingDate-date-time         | pricingDate      | "2026-12-01T23:00:00Z"
            pricingDate-local-date-time   | pricingDate      | "2026-12-01T23:00:00"
            pricingDate-blank             | pricingDate      | ""
            pricingDate-spaces            | pricingDate      | "  "
            pricingDate-padded            | pricingDate      | " 2026-12-01 "
            pricingDate-other-format      | pricingDate      | "01/12/2026"
            pricingDate-impossible        | pricingDate      | "2026-02-30"
            termStartDate-number          | termStartDate    | 2026
            termStartDate-array           | termStartDate    | [2026,12,1]
            termStartDate-date-time       | termStartDate    | "2026-12-01T23:00:00Z"
            termStartDate-local-date-time | termStartDate    | "2026-12-01T23:00:00"
            termStartDate-blank           | termStartDate    | ""
            termStartDate-spaces          | termStartDate    | "  "
            termStartDate-padded          | termStartDate    | " 2026-12-01 "
            termStartDate-impossible      | termStartDate    | "2026-02-30"
            duration-2.9                  | durationInMonths | 2.9
            duration-12.9                 | durationInMonths | 12.9
            duration-exponent             | durationInMonths | 1.29e1
            duration-whole-float          | durationInMonths | 12.0
            duration-string-fraction      | durationInMonths | "12.9"
            quantity-2.9                  | quantity         | 2.9
            quantity-12.9                 | quantity         | 12.9
            quantity-exponent             | quantity         | 1.29e1
            quantity-whole-float          | quantity         | 3.0
            quantity-string-fraction      | quantity         | "2.9"
            """)
    void refusesCoercedInputAndRecordsNothing(String name, String field, String value) throws Exception {
        List<Long> before = recorded();

        HttpResponse<String> response = send(body(field, value));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.body()).contains("MALFORMED_REQUEST");
        assertThat(recorded()).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            termStartDate-omitted | region        | "NA"
            termStartDate-null    | termStartDate | null
            termStartDate-valid   | termStartDate | "2026-12-15"
            integers-valid        | quantity      | 12
            """)
    void stillPricesValidInputOnce(String name, String field, String value) throws Exception {
        List<Long> before = recorded();

        HttpResponse<String> response = send(body(field, value));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(recorded()).containsExactlyElementsOf(before.stream().map(count -> count + 1).toList());
    }

    /** Pricing audit rows, BC-20 entries and LinesPriced outbox rows. */
    private List<Long> recorded() {
        return new ArrayList<>(List.of(pricingAudit.count(),
                jdbc.queryForObject("select count(*) from pricing.audit_entries", Long.class),
                outbox.findAll().stream().filter(event -> KafkaTopics.LINES_PRICED.equals(event.getTopic())).count()));
    }

    /** A valid body with one member replaced (or added, for termStartDate). */
    private static String body(String field, String value) {
        String member = "\"" + field + "\":" + value;
        String date = field.equals("pricingDate") ? member : VALID_DATE;
        String months = field.equals("durationInMonths") ? member : VALID_MONTHS;
        String quantity = field.equals("quantity") ? member : VALID_QUANTITY;
        String term = field.equals("termStartDate") ? "," + member : "";
        return """
                {"configurationHash":"%s","customerExternalId":"%s","currency":"USD",%s,%s%s,"region":"NA",
                 "lines":[{"productExternalId":"P1",%s}]}
                """.formatted("f".repeat(64), CUSTOMER, months, date, term, quantity);
    }

    private HttpResponse<String> send(String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/pricing/price-lines"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
