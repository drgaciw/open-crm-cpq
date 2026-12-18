package com.opencrm.pricing.lines;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRegion;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.pooling.PoolingProperties;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The price-lines slice loads with pooling off, and the required QuantityPooling bean is inert.
 * Same application slice that Backend Integration boots for PriceLinesApiIntegrationTest.
 */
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
class QuantityPoolingOffContextIntegrationTest {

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

    @LocalServerPort
    private int port;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private QuantityPooling quantityPooling;
    @Autowired
    private PoolingProperties poolingProperties;
    @Autowired
    private CustomerRepository customers;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void contextLoadsWithPoolingOffAndAnInertQuantityPoolingBean() throws Exception {
        assertThat(context.getBeansOfType(QuantityPooling.class)).hasSize(1);
        assertThat(quantityPooling.isInert()).isTrue();
        assertThat(poolingProperties.isEnabled()).isFalse();
        assertThat(poolingProperties.getSchedules()).isEmpty();
        assertThat(context.getBeansOfType(PricingProcedureService.class)).isEmpty();
        assertThat(context.getBeansOfType(WaterfallExecutor.class)).isEmpty();

        customers.save(Customer.builder().externalId("CUST-POOL-OFF").name("Pool Off")
                .region(CustomerRegion.values()[0]).churnScore(10).build());
        String body = """
                {"configurationHash":"%s","customerExternalId":"CUST-POOL-OFF","currency":"USD","durationInMonths":12,
                 "pricingDate":"2026-12-01","region":"NA","lines":[{"productExternalId":"P1","quantity":3}]}
                """.formatted("f".repeat(64));
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/pricing/price-lines"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode line = json.readTree(response.body()).get("data").get("lines").get(0);
        assertThat(line.get("finalPrice").get("amount").decimalValue()).isEqualByComparingTo("300");
        assertThat(line.get("pool")).isNull();
    }
}
