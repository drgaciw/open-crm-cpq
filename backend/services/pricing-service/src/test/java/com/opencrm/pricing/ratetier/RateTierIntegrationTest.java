package com.opencrm.pricing.ratetier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-337 (BC-03-12) PostgreSQL 16 Testcontainers integration suite:
 * <ul>
 *   <li>Full Spring Boot + Hibernate {@code ddl-auto=validate} + Flyway {@code V1..V20} + JWT security chain</li>
 *   <li>Create, resolve, get-by-UUID, deterministic evaluate across GRADUATED/VOLUME/STAIRSTEP</li>
 *   <li>{@code btree_gist} non-overlap enforcement (409 {@code RATE_TIER_SCHEDULE_OVERLAP}) within same tenant,
 *       independent across tenants/metrics/adjacent windows</li>
 *   <li>Cross-tenant isolation (404) and missing JWT {@code tid} refusal (403 {@code TENANT_REQUIRED})</li>
 *   <li>Flyway V20 migrate -> manual rollback {@code db/rollback/V20__drop_rate_tier_schedules.sql} -> re-migrate</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = RateTierIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.profiles.active=test",
                "server.address=127.0.0.1",
                "opencrm.security.mode=jwt",
                "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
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
@DisplayName("DRG-337 PostgreSQL 16 rate-tier persistence, btree_gist overlap, JWT tenancy, and V20 rollback IT")
class RateTierIntegrationTest {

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
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @EnableJpaAuditing
    @EntityScan(basePackageClasses = {RateTierSchedule.class, RateTier.class})
    @EnableJpaRepositories(basePackageClasses = RateTierScheduleRepository.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            RateTierSecurityConfiguration.class,
            RateTierController.class,
            RateTierService.class,
            PricingClockConfig.class,
            GlobalExceptionHandler.class
    })
    static class App {
    }

    private static final String BASE = RateTierController.PATH;
    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    @LocalServerPort
    private int port;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    @DisplayName("creates, resolves, evaluates GRADUATED/VOLUME/STAIRSTEP deterministically with btree_gist overlap & cross-tenant 404")
    void endToEndPersistenceEvaluationOverlapAndTenancy() throws Exception {
        String adminA = TestTokens.user("admin-a", "Admin").tenant(TENANT_A).bearer();
        String userA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A).bearer();
        String internalA = TestTokens.service("quote-service", "Internal.Invoke").tenant(TENANT_A).bearer();
        String adminB = TestTokens.user("admin-b", "Admin").tenant(TENANT_B).bearer();
        String userB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B).bearer();

        // 1. Admin creates GRADUATED schedule in Tenant A [2026-01-01..2026-06-30]
        String gradBody = """
                {
                  "productExternalId": "SKU-IT-GRAD",
                  "metricCode": "API_CALL",
                  "currencyCode": "USD",
                  "tierModel": "GRADUATED",
                  "unitOfMeasure": "CALL",
                  "validFrom": "2026-01-01",
                  "validTo": "2026-06-30",
                  "scheduleVersion": 1,
                  "description": "H1 2026 graduated API calls",
                  "tiers": [
                    {"tierOrder": 1, "lowerBound": 0, "upperBound": 100, "unitRate": 1.0000, "flatFee": 10.00},
                    {"tierOrder": 2, "lowerBound": 100, "upperBound": 500, "unitRate": 0.7500, "flatFee": 5.00},
                    {"tierOrder": 3, "lowerBound": 500, "upperBound": null, "unitRate": 0.5000, "flatFee": 0.00}
                  ]
                }
                """;
        JsonNode createdA = data(send("POST", BASE, gradBody, adminA), 201);
        String uuidA = createdA.get("uuid").asText();
        assertThat(uuidA).isNotBlank();
        assertThat(createdA.get("tenantId").asText()).isEqualTo(TENANT_A);
        assertThat(createdA.get("tiers")).hasSize(3);

        // 2. Overlapping window in same tenant (including shared boundary day 2026-06-30) -> 409 RATE_TIER_SCHEDULE_OVERLAP
        String overlappingBody = gradBody
                .replace("\"validFrom\": \"2026-01-01\"", "\"validFrom\": \"2026-06-30\"")
                .replace("\"validTo\": \"2026-06-30\"", "\"validTo\": null");
        HttpResponse<String> overlapResp = send("POST", BASE, overlappingBody, adminA);
        assertThat(overlapResp.statusCode()).as(overlapResp.body()).isEqualTo(409);
        assertThat(overlapResp.body()).contains(RateTierService.OVERLAP_CODE);

        // 3. Adjacent window [2026-07-01..null] in same tenant -> 201 Created
        String adjacentBody = gradBody
                .replace("\"validFrom\": \"2026-01-01\"", "\"validFrom\": \"2026-07-01\"")
                .replace("\"validTo\": \"2026-06-30\"", "\"validTo\": null")
                .replace("\"scheduleVersion\": 1", "\"scheduleVersion\": 2");
        JsonNode createdH2 = data(send("POST", BASE, adjacentBody, adminA), 201);
        assertThat(createdH2.get("scheduleVersion").asInt()).isEqualTo(2);

        // 4. Same window in Tenant B -> 201 Created (btree_gist scoped per tenant_id) + STAIRSTEP on distinct metric
        JsonNode createdB = data(send("POST", BASE, gradBody.replace("GRADUATED", "VOLUME"), adminB), 201);
        assertThat(createdB.get("tenantId").asText()).isEqualTo(TENANT_B);
        assertThat(createdB.get("tierModel").asText()).isEqualTo("VOLUME");

        String stairstepBody = """
                {
                  "productExternalId": "SKU-IT-GRAD",
                  "metricCode": "STORAGE_GB",
                  "currencyCode": "USD",
                  "tierModel": "STAIRSTEP",
                  "unitOfMeasure": "GB",
                  "validFrom": "2026-01-01",
                  "validTo": null,
                  "tiers": [
                    {"tierOrder": 1, "lowerBound": 0, "upperBound": 100, "unitRate": 0.0000, "flatFee": 50.00},
                    {"tierOrder": 2, "lowerBound": 100, "upperBound": null, "unitRate": 0.0000, "flatFee": 200.00}
                  ]
                }
                """;
        data(send("POST", BASE, stairstepBody, adminA), 201);
        JsonNode evalStair = data(send("POST", BASE + "/evaluate", """
                {"productExternalId":"SKU-IT-GRAD","metricCode":"STORAGE_GB","currencyCode":"USD","asOfDate":"2026-03-15","estimatedQuantity":250}
                """, userA), 200);
        assertThat(evalStair.get("totalAmount").decimalValue()).isEqualByComparingTo("200.00");
        assertThat(evalStair.get("effectiveUnitRate").decimalValue()).isEqualByComparingTo("0.8000");

        // 5. Resolve at both window edges in Tenant A; outside window -> 404
        JsonNode resolvedEdge1 = data(send("GET",
                BASE + "/resolve?productExternalId=SKU-IT-GRAD&metricCode=API_CALL&currencyCode=USD&asOfDate=2026-01-01",
                null, userA), 200);
        assertThat(resolvedEdge1.get("uuid").asText()).isEqualTo(uuidA);
        JsonNode resolvedEdge2 = data(send("GET",
                BASE + "/resolve?productExternalId=SKU-IT-GRAD&metricCode=API_CALL&currencyCode=USD&asOfDate=2026-06-30",
                null, userA), 200);
        assertThat(resolvedEdge2.get("uuid").asText()).isEqualTo(uuidA);
        assertThat(send("GET",
                BASE + "/resolve?productExternalId=SKU-IT-GRAD&metricCode=API_CALL&currencyCode=USD&asOfDate=2025-12-31",
                null, userA).statusCode()).isEqualTo(404);

        // 6. Evaluate by scheduleUuid and by lookup key -> deterministic identical total & traceDigest
        JsonNode evalByUuid = data(send("POST", BASE + "/evaluate", """
                {"scheduleUuid":"%s","asOfDate":"2026-03-15","estimatedQuantity":650}
                """.formatted(uuidA), userA), 200);
        JsonNode evalByKey = data(send("POST", BASE + "/evaluate", """
                {"productExternalId":"SKU-IT-GRAD","metricCode":"API_CALL","currencyCode":"USD","asOfDate":"2026-03-15","estimatedQuantity":650}
                """, internalA), 200);

        assertThat(evalByUuid.get("totalAmount").decimalValue()).isEqualByComparingTo("490.00");
        assertThat(evalByUuid.get("effectiveUnitRate").decimalValue()).isEqualByComparingTo("0.7538");
        assertThat(evalByUuid.get("priceElements")).hasSize(3);
        assertThat(evalByUuid.get("tierBreakdowns")).hasSize(3);
        assertThat(evalByUuid.get("traceDigest").asText()).matches("^[0-9a-f]{64}$");
        assertThat(evalByKey.get("traceDigest").asText()).isEqualTo(evalByUuid.get("traceDigest").asText());

        // 7. Tenant B evaluates its own VOLUME schedule -> 650 * 0.50 = 325.00
        JsonNode evalB = data(send("POST", BASE + "/evaluate", """
                {"productExternalId":"SKU-IT-GRAD","metricCode":"API_CALL","currencyCode":"USD","asOfDate":"2026-03-15","estimatedQuantity":650}
                """, userB), 200);
        assertThat(evalB.get("totalAmount").decimalValue()).isEqualByComparingTo("325.00");

        // 8. Cross-tenant GET /{uuid} and POST /evaluate by Tenant A's UUID from Tenant B -> 404
        assertThat(send("GET", BASE + "/" + uuidA, null, userB).statusCode()).isEqualTo(404);
        assertThat(send("POST", BASE + "/evaluate", """
                {"scheduleUuid":"%s","estimatedQuantity":100}
                """.formatted(uuidA), userB).statusCode()).isEqualTo(404);

        // 9. Missing/blank JWT tid -> 403 TENANT_REQUIRED
        String blankTid = TestTokens.user("no-tid", "Admin").tenant("").bearer();
        HttpResponse<String> noTidResp = send("GET", BASE + "/" + uuidA, null, blankTid);
        assertThat(noTidResp.statusCode()).isEqualTo(403);
        assertThat(noTidResp.body()).contains(RateTierService.TENANT_REQUIRED_CODE);
    }

    @Test
    @DisplayName("Flyway V20 migrates cleanly, manual rollback V20 drops tables & history row without CASCADE, and re-migrates cleanly")
    void flywayV20MigrateRollbackRemigrate() throws Exception {
        // Use a dedicated database inside the same PostgreSQL 16 container so the Spring test schema stays intact.
        var adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS pricing_v20_rollback_it");
            stmt.execute("CREATE DATABASE pricing_v20_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/pricing_v20_rollback_it");
        var ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        // 1. Migrate V1..V20
        Flyway flyway = Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("20")
                .load();
        flyway.migrate();

        assertThat(tableExists(jdbc, "rate_tier_schedules")).isTrue();
        assertThat(tableExists(jdbc, "rate_tiers")).isTrue();
        assertThat(v20HistoryCount(jdbc)).isEqualTo(1);

        // 2. Execute manual rollback script db/rollback/V20__drop_rate_tier_schedules.sql
        String rollbackSql = new ClassPathResource("db/rollback/V20__drop_rate_tier_schedules.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        String executableSql = rollbackSql.lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");
        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        assertThat(tableExists(jdbc, "rate_tiers")).isFalse();
        assertThat(tableExists(jdbc, "rate_tier_schedules")).isFalse();
        assertThat(v20HistoryCount(jdbc)).isEqualTo(0);

        // 3. Re-migrate V20 cleanly
        var remigrateResult = Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("20")
                .load()
                .migrate();
        assertThat(remigrateResult.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(jdbc, "rate_tier_schedules")).isTrue();
        assertThat(tableExists(jdbc, "rate_tiers")).isTrue();
        assertThat(v20HistoryCount(jdbc)).isEqualTo(1);

        // 4. Verify PostgreSQL btree_gist exclusion constraint directly at DB layer after re-migration
        jdbc.update("""
                INSERT INTO pricing.rate_tier_schedules
                    (uuid, tenant_id, product_external_id, metric_code, currency_code, tier_model, valid_from, valid_to)
                VALUES (?, ?, ?, ?, ?, ?, ?::date, ?::date)
                """, "aaaa1111-1111-4111-8111-111111111111", TENANT_A, "SKU-DB", "API_CALL", "USD",
                "GRADUATED", "2026-01-01", "2026-06-30");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pricing.rate_tier_schedules
                    (uuid, tenant_id, product_external_id, metric_code, currency_code, tier_model, valid_from, valid_to)
                VALUES (?, ?, ?, ?, ?, ?, ?::date, ?::date)
                """, "aaaa2222-2222-4222-8222-222222222222", TENANT_A, "SKU-DB", "API_CALL", "USD",
                "GRADUATED", "2026-06-30", null))
                .satisfies(ex -> assertThat(rootMessage(ex)).contains("rate_tier_schedules_no_overlap"));
    }

    private static String rootMessage(Throwable ex) {
        Throwable curr = ex;
        while (curr.getCause() != null && curr.getCause() != curr) {
            curr = curr.getCause();
        }
        return curr.getMessage() == null ? "" : curr.getMessage();
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'pricing' AND table_name = ?",
                Integer.class, tableName);
        return count != null && count == 1;
    }

    private static int v20HistoryCount(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '20'",
                Integer.class);
        return count == null ? 0 : count;
    }

    private HttpResponse<String> send(String method, String path, String payload, String bearer) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (bearer != null) {
            req.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.noBody();
        if (payload != null) {
            req.header("Content-Type", "application/json");
            body = HttpRequest.BodyPublishers.ofString(payload);
        }
        return client.send(req.method(method, body).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode data(HttpResponse<String> response, int expectedStatus) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        return json.readTree(response.body()).get("data");
    }
}
