package com.opencrm.pricing.guidance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-438: controller, service, JPA mapping and the real repository queries against PostgreSQL
 * (Flyway V14 applied, hibernate ddl-auto=validate).
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = GuidanceBandApiIntegrationTest.App.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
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
class GuidanceBandApiIntegrationTest {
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
    @EntityScan(basePackageClasses = GuidanceBand.class)
    @EnableJpaRepositories(basePackageClasses = GuidanceBandRepository.class)
    @Import({GuidanceBandController.class, GuidanceBandService.class, GuidanceBandMapperImpl.class,
            GlobalExceptionHandler.class})
    static class App {}

    @LocalServerPort
    private int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    private static final String BASE = "/api/v1/pricing/guidance-bands";

    private static String body(String segment, String product, String volFrom, String volTo,
                               String effFrom, String effTo, String version,
                               String floor, String target, String ceiling) {
        return """
                {"segment":"%s","productExternalId":%s,"volumeFrom":%s,"volumeTo":%s,
                 "floorPct":%s,"targetPct":%s,"ceilingPct":%s,
                 "effectiveFrom":"%s","effectiveTo":%s,"bandSetVersion":"%s"}
                """.formatted(segment, quote(product), volFrom, volTo == null ? "null" : volTo,
                floor, target, ceiling, effFrom, quote(effTo), version);
    }

    private static String quote(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    @Test
    void recordsAndResolvesBandsWithPrecedenceBoundariesAndVersioning() throws Exception {
        // Segment MID_MARKET (unused elsewhere): segment-wide tiers in H1 2026, then a revised H2 band set.
        assertThat(send("POST", BASE, body("MID_MARKET", null, "0", "100", "2026-01-01", "2026-06-30",
                "2026-H1", "0.10", "0.20", "0.30")).statusCode()).isEqualTo(201);
        assertThat(send("POST", BASE, body("MID_MARKET", null, "100", null, "2026-01-01", "2026-06-30",
                "2026-H1", "0.08", "0.15", "0.25")).statusCode()).isEqualTo(201);
        assertThat(send("POST", BASE, body("MID_MARKET", null, "0", null, "2026-07-01", null,
                "2026-H2", "0.12", "0.22", "0.32")).statusCode()).isEqualTo(201);
        // product-specific override
        assertThat(send("POST", BASE, body("MID_MARKET", "SKU-A", "0", null, "2026-01-01", null,
                "2026-SKU", "0.30", "0.40", "0.50")).statusCode()).isEqualTo(201);

        // volume boundary: 99.9999 in first tier, 100 (inclusive from) in second tier
        JsonNode tier1 = data(send("GET", resolve("MID_MARKET", "SKU-ZZ", "99.9999", "2026-03-01"), null), 200);
        assertThat(tier1.get("band").get("floorPct").decimalValue()).isEqualByComparingTo("0.10");
        assertThat(tier1.get("band").get("bandSetVersion").asText()).isEqualTo("2026-H1");
        assertThat(tier1.get("band").get("id").asLong()).isPositive();
        assertThat(tier1.get("matchedScope").asText()).isEqualTo("SEGMENT");

        JsonNode tier2 = data(send("GET", resolve("MID_MARKET", "SKU-ZZ", "100", "2026-03-01"), null), 200);
        assertThat(tier2.get("band").get("targetPct").decimalValue()).isEqualByComparingTo("0.15");

        // asOf: inclusive effectiveTo (Jun 30) still H1; Jul 1 is the H2 band set
        JsonNode lastDay = data(send("GET", resolve("MID_MARKET", null, "5", "2026-06-30"), null), 200);
        assertThat(lastDay.get("band").get("bandSetVersion").asText()).isEqualTo("2026-H1");
        JsonNode nextDay = data(send("GET", resolve("MID_MARKET", null, "5", "2026-07-01"), null), 200);
        assertThat(nextDay.get("band").get("bandSetVersion").asText()).isEqualTo("2026-H2");
        assertThat(nextDay.get("band").get("ceilingPct").decimalValue()).isEqualByComparingTo("0.32");

        // product-specific beats segment-wide
        JsonNode product = data(send("GET", resolve("MID_MARKET", "SKU-A", "5", "2026-03-01"), null), 200);
        assertThat(product.get("matchedScope").asText()).isEqualTo("PRODUCT");
        assertThat(product.get("band").get("bandSetVersion").asText()).isEqualTo("2026-SKU");

        // overlap rejected (application check) with HTTP 409 and stable error code (DRG-1023 AC-MG-3)
        HttpResponse<String> overlap = send("POST", BASE, body("MID_MARKET", null, "50", "150", "2026-02-01",
                "2026-03-01", "dup", "0.1", "0.2", "0.3"));
        assertThat(overlap.statusCode()).isEqualTo(409);
        assertThat(json.readTree(overlap.body()).toString()).contains("GUIDANCE_BAND_OVERLAP");

        // invalid ordering rejected
        assertThat(send("POST", BASE, body("STARTUP", null, "0", null, "2026-01-01", null, "bad",
                "0.3", "0.2", "0.4")).statusCode()).isEqualTo(400);

        // not found: 404 with a reason that names the inputs
        HttpResponse<String> missing = send("GET", resolve("MID_MARKET", null, "5", "2025-12-31"), null);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("MID_MARKET").contains("2025-12-31");
    }

    private static String resolve(String segment, String product, String volume, String asOf) {
        return BASE + "/resolve?segment=" + segment + "&volume=" + volume + "&asOf=" + asOf
                + (product == null ? "" : "&productExternalId=" + product);
    }

    private HttpResponse<String> send(String method, String path, String payload) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        HttpRequest.BodyPublisher bodyPublisher = HttpRequest.BodyPublishers.noBody();
        if (payload != null) {
            request.header("Content-Type", "application/json");
            bodyPublisher = HttpRequest.BodyPublishers.ofString(payload);
        }
        return client.send(request.method(method, bodyPublisher).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response, int status) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body()).get("data");
    }
}
