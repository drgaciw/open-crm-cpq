package com.opencrm.pricing.procedure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** DRG-432: controller, service, JPA mapping and outbox against PostgreSQL (all migrations, ddl-auto=validate). */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = PricingProcedureApiIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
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
class PricingProcedureApiIntegrationTest {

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
    @EntityScan(basePackageClasses = {PricingProcedure.class, OutboxEvent.class})
    @EnableJpaRepositories(basePackageClasses = {PricingProcedureRepository.class, OutboxEventRepository.class})
    @Import({PricingProcedureController.class, PricingProcedureService.class, OutboxEventPublisher.class,
            PricingClockConfig.class, GlobalExceptionHandler.class})
    static class App {
        @Bean
        ObjectMapper outboxObjectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }
    }

    private static final String BASE = "/api/v1/pricing/procedures";

    @LocalServerPort
    private int port;
    @Autowired
    private OutboxEventRepository outbox;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void definesVersionsReleasesAndWritesOneOutboxEventPerRelease() throws Exception {
        String body = """
                {"procedureKey":"standard","name":"Standard",
                 "stages":["LIST_PRICE","ADJUSTMENTS","TIER_VOLUME","MARGIN_GUIDANCE"]}
                """;
        assertThat(data(send("POST", BASE, body), 201).get("versionNumber").asInt()).isEqualTo(1);
        assertThat(data(send("POST", BASE, body), 201).get("versionNumber").asInt()).isEqualTo(2);
        assertThat(send("GET", BASE + "/standard/released", null).statusCode()).isEqualTo(404);
        assertThat(released()).isEmpty();

        JsonNode released = data(send("POST", BASE + "/standard/versions/1/release", null), 200);
        assertThat(released.get("status").asText()).isEqualTo("RELEASED");
        assertThat(released.get("releasedAt").isNull()).isFalse();
        // stage order survives the round trip through the database
        assertThat(data(send("GET", BASE + "/standard/released", null), 200).get("stages").toString())
                .isEqualTo("[\"LIST_PRICE\",\"ADJUSTMENTS\",\"TIER_VOLUME\",\"MARGIN_GUIDANCE\"]");

        assertThat(released()).singleElement().satisfies(event -> {
            JsonNode payload = json.readTree(event.getPayload());
            assertThat(payload.get("procedureKey").asText()).isEqualTo("standard");
            assertThat(payload.get("versionNumber").asInt()).isEqualTo(1);
            assertThat(payload.get("stages").get(1).asText()).isEqualTo("ADJUSTMENTS");
        });

        HttpResponse<String> again = send("POST", BASE + "/standard/versions/1/release", null);
        assertThat(again.statusCode()).isEqualTo(400);
        assertThat(again.body()).contains("PRICING_PROCEDURE_ALREADY_RELEASED");
        assertThat(released()).hasSize(1);

        HttpResponse<String> invalid = send("POST", BASE,
                "{\"procedureKey\":\"bad\",\"name\":\"Bad\",\"stages\":[\"ADJUSTMENTS\"]}");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(invalid.body()).contains("PRICING_PROCEDURE_INVALID");
        assertThat(send("POST", BASE + "/standard/versions/9/release", null).statusCode()).isEqualTo(404);
    }

    private List<OutboxEvent> released() {
        return outbox.findAll().stream()
                .filter(event -> KafkaTopics.PRICING_PROCEDURE_RELEASED.equals(event.getTopic()))
                .toList();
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
