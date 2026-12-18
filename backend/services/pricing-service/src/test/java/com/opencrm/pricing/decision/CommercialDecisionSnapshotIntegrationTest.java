package com.opencrm.pricing.decision;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-612 (W22.1) PostgreSQL 16 Testcontainers integration suite:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1..V21} in schema {@code pricing}</li>
 *   <li>Confirm, idempotent replay, {@code 409 IDEMPOTENCY_CONFLICT}, {@code 422 PREVIEW_CANNOT_CONFIRM},
 *       {@code verify-digest}, and cross-tenant {@code 404}</li>
 *   <li>Database immutability triggers rejecting {@code UPDATE}, {@code DELETE}, and {@code TRUNCATE}
 *       with {@code SQLSTATE 42501}</li>
 *   <li>Flyway {@code V21} migrate -> manual non-CASCADE rollback -> re-migrate pinned with {@code .target("21")}</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = CommercialDecisionSnapshotIntegrationTest.App.class,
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
                "spring.datasource.hikari.maximum-pool-size=8",
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
@DisplayName("DRG-612 PostgreSQL 16 commercial decision snapshot persistence, 42501 immutability triggers, and V21 rollback IT")
class CommercialDecisionSnapshotIntegrationTest {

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
    @EntityScan(basePackageClasses = CommercialDecisionSnapshot.class)
    @EnableJpaRepositories(basePackageClasses = CommercialDecisionSnapshotRepository.class)
    @Import({
            TestJwtDecoderConfiguration.class,
            CommercialDecisionSecurityConfiguration.class,
            CommercialDecisionController.class,
            CommercialDecisionSnapshotService.class,
            PricingClockConfig.class,
            GlobalExceptionHandler.class
    })
    static class App {
    }

    private static final String BASE = CommercialDecisionController.PATH;
    private static final String TENANT_A = "11111111-1111-4111-8111-111111111111";
    private static final String TENANT_B = "22222222-2222-4222-8222-222222222222";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    @DisplayName("confirms, replays idempotently, rejects conflict & preview, verifies digest, isolates tenants, and blocks UPDATE/DELETE/TRUNCATE with 42501")
    void endToEndConfirmReplayConflictVerifyAndImmutabilityTriggers() throws Exception {
        String userA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A).bearer();
        String userB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B).bearer();

        // 1. previewOnly=true -> 422 PREVIEW_CANNOT_CONFIRM (zero rows written)
        String previewBody = """
                {
                  "idempotencyKey": "pg-preview-1",
                  "quoteId": "Q-612",
                  "quoteLineId": "QL-1",
                  "policyId": "RENEWAL_EXIT",
                  "policyVersion": "v2026.1",
                  "pricingMode": "RENEWAL_EXIT_RATE",
                  "scheduleRevision": 4,
                  "currencyCode": "USD",
                  "confirmedUnitPrice": 120.5000,
                  "confirmedExtendedAmount": 1205.0000,
                  "inputsJson": {"qty": 10, "base": 115},
                  "outputsJson": {"unit": 120.5, "extended": 1205},
                  "explanationsJson": ["RENEWAL_UPLIFT_APPLIED"],
                  "previewOnly": true
                }
                """;
        HttpResponse<String> previewResp = send("POST", BASE + "/confirm", previewBody, userA);
        assertThat(previewResp.statusCode()).isEqualTo(422);
        assertThat(previewResp.body()).contains(CommercialDecisionSnapshotService.PREVIEW_CANNOT_CONFIRM);

        // 2. Confirm -> 201 Created
        String confirmBody = previewBody
                .replace("pg-preview-1", "pg-confirm-1")
                .replace("\"previewOnly\": true", "\"previewOnly\": false");
        JsonNode confirmed = data(send("POST", BASE + "/confirm", confirmBody, userA), 201);
        String id = confirmed.get("id").asText();
        String digest = confirmed.get("snapshotDigest").asText();
        assertThat(digest).matches("^[0-9a-f]{64}$");
        assertThat(confirmed.get("idempotentReplay").asBoolean()).isFalse();

        // 3. Idempotent replay with reordered JSON keys -> 200 OK, identical id & digest
        String replayBody = confirmBody.replace("{\"qty\": 10, \"base\": 115}", "{\"base\": 115, \"qty\": 10}");
        JsonNode replayed = data(send("POST", BASE + "/confirm", replayBody, userA), 200);
        assertThat(replayed.get("id").asText()).isEqualTo(id);
        assertThat(replayed.get("snapshotDigest").asText()).isEqualTo(digest);
        assertThat(replayed.get("idempotentReplay").asBoolean()).isTrue();

        // 4. Same idempotencyKey + different unit price -> 409 IDEMPOTENCY_CONFLICT
        String conflictBody = confirmBody.replace("120.5000", "130.0000");
        HttpResponse<String> conflictResp = send("POST", BASE + "/confirm", conflictBody, userA);
        assertThat(conflictResp.statusCode()).isEqualTo(409);
        assertThat(conflictResp.body()).contains(CommercialDecisionSnapshotService.IDEMPOTENCY_CONFLICT);

        // 5. GET /{id} and POST /{id}/verify-digest in Tenant A -> 200; cross-tenant B -> 404
        JsonNode fetched = data(send("GET", BASE + "/" + id, null, userA), 200);
        assertThat(fetched.get("snapshotDigest").asText()).isEqualTo(digest);
        JsonNode verified = data(send("POST", BASE + "/" + id + "/verify-digest", null, userA), 200);
        assertThat(verified.get("digestValid").asBoolean()).isTrue();
        assertThat(verified.get("recomputedDigest").asText()).isEqualTo(digest);

        assertThat(send("GET", BASE + "/" + id, null, userB).statusCode()).isEqualTo(404);
        assertThat(send("POST", BASE + "/" + id + "/verify-digest", null, userB).statusCode()).isEqualTo(404);

        // 6. Direct SQL UPDATE, DELETE, and TRUNCATE blocked with SQLSTATE 42501
        assertSqlState42501(() -> jdbc.update(
                "UPDATE pricing.commercial_decision_snapshots SET policy_version = 'tampered' WHERE id = ?::uuid", id));
        assertSqlState42501(() -> jdbc.update(
                "DELETE FROM pricing.commercial_decision_snapshots WHERE id = ?::uuid", id));
        assertSqlState42501(() -> jdbc.execute("TRUNCATE TABLE pricing.commercial_decision_snapshots"));
    }

    @Test
    @DisplayName("Flyway V21 migrates cleanly (.target=21), manual non-CASCADE rollback removes version 21, and re-migrates cleanly")
    void flywayV21MigrateRollbackRemigrate() throws Exception {
        var adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS pricing_v21_rollback_it");
            stmt.execute("CREATE DATABASE pricing_v21_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/pricing_v21_rollback_it");
        var ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);

        // 1. Migrate V1..V21 (pinned with .target("21"))
        Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("21")
                .load()
                .migrate();

        assertThat(tableExists(rollbackJdbc, "commercial_decision_snapshots")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "21")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "20")).isEqualTo(1);

        // 2. Execute manual non-CASCADE rollback script
        String rollbackSql = new ClassPathResource("db/rollback/V21__revert_commercial_decision_snapshots.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        String executableSql = rollbackSql.lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");
        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        assertThat(tableExists(rollbackJdbc, "commercial_decision_snapshots")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "21")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "20")).isEqualTo(1);

        // 3. Re-migrate V21 cleanly (pinned with .target("21"))
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("21")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "commercial_decision_snapshots")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "21")).isEqualTo(1);
    }

    @Test
    @DisplayName("DRG-1017 concurrent identical confirmations recover cleanly outside aborted tx (1x 201, N-1x 200 replay, zero 500s)")
    void concurrentIdenticalConfirmationsRecoverWithoutAbortedTransactionErrors() throws Exception {
        String userA = TestTokens.user("rep-race-id", "CPQ.User").tenant(TENANT_A).bearer();
        int threads = 6;
        int rounds = 5;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                String key = "pg-concurrent-identical-" + round;
                CountDownLatch ready = new CountDownLatch(threads);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<HttpResponse<String>>> futures = new ArrayList<>();

                for (int t = 0; t < threads; t++) {
                    final int idx = t;
                    String inputs = (idx % 2 == 0)
                            ? "{\"qty\": 10, \"base\": 115}"
                            : "{\"base\": 115, \"qty\": 10}";
                    String body = """
                            {
                              "idempotencyKey": "%s",
                              "quoteId": "Q-612-RACE",
                              "quoteLineId": "QL-1",
                              "policyId": "RENEWAL_EXIT",
                              "policyVersion": "v2026.1",
                              "pricingMode": "RENEWAL_EXIT_RATE",
                              "scheduleRevision": 4,
                              "currencyCode": "USD",
                              "confirmedUnitPrice": 120.5000,
                              "confirmedExtendedAmount": 1205.0000,
                              "inputsJson": %s,
                              "outputsJson": {"unit": 120.5, "extended": 1205},
                              "explanationsJson": ["RENEWAL_UPLIFT_APPLIED"],
                              "previewOnly": false
                            }
                            """.formatted(key, inputs);
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        return send("POST", BASE + "/confirm", body, userA);
                    }));
                }

                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                int createdCount = 0;
                int replayedCount = 0;
                List<String> ids = new ArrayList<>();
                List<String> digests = new ArrayList<>();
                for (Future<HttpResponse<String>> future : futures) {
                    HttpResponse<String> resp = future.get(30, TimeUnit.SECONDS);
                    assertThat(resp.statusCode())
                            .as("Round %d unexpected response: %s", round, resp.body())
                            .isIn(200, 201);
                    JsonNode data = json.readTree(resp.body()).get("data");
                    ids.add(data.get("id").asText());
                    digests.add(data.get("snapshotDigest").asText());
                    if (resp.statusCode() == 201) {
                        assertThat(data.get("idempotentReplay").asBoolean()).isFalse();
                        createdCount++;
                    } else {
                        assertThat(data.get("idempotentReplay").asBoolean()).isTrue();
                        replayedCount++;
                    }
                }

                assertThat(createdCount).isEqualTo(1);
                assertThat(replayedCount).isEqualTo(threads - 1);
                assertThat(Set.copyOf(ids)).hasSize(1);
                assertThat(Set.copyOf(digests)).hasSize(1);

                Integer rowCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM pricing.commercial_decision_snapshots WHERE tenant_id = ? AND idempotency_key = ?",
                        Integer.class, TENANT_A, key);
                assertThat(rowCount).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("DRG-1017 concurrent conflicting confirmations recover cleanly outside aborted tx (1x 201, N-1x 409 IDEMPOTENCY_CONFLICT, zero 500s)")
    void concurrentConflictingConfirmationsReturn409WithoutAbortedTransactionErrors() throws Exception {
        String userA = TestTokens.user("rep-race-conflict", "CPQ.User").tenant(TENANT_A).bearer();
        int threads = 6;
        int rounds = 5;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < rounds; round++) {
                String key = "pg-concurrent-conflict-" + round;
                CountDownLatch ready = new CountDownLatch(threads);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<HttpResponse<String>>> futures = new ArrayList<>();

                for (int t = 0; t < threads; t++) {
                    final int idx = t;
                    String unitPrice = (120 + idx) + ".5000";
                    String extended = ((120 + idx) * 10 + 5) + ".0000";
                    String body = """
                            {
                              "idempotencyKey": "%s",
                              "quoteId": "Q-612-CONFLICT",
                              "quoteLineId": "QL-1",
                              "policyId": "RENEWAL_EXIT",
                              "policyVersion": "v2026.1",
                              "pricingMode": "RENEWAL_EXIT_RATE",
                              "scheduleRevision": 4,
                              "currencyCode": "USD",
                              "confirmedUnitPrice": %s,
                              "confirmedExtendedAmount": %s,
                              "inputsJson": {"qty": 10, "variant": %d},
                              "outputsJson": {"unit": %s},
                              "explanationsJson": ["RENEWAL_UPLIFT_APPLIED"],
                              "previewOnly": false
                            }
                            """.formatted(key, unitPrice, extended, idx, unitPrice);
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                        return send("POST", BASE + "/confirm", body, userA);
                    }));
                }

                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();

                int createdCount = 0;
                int conflictCount = 0;
                for (Future<HttpResponse<String>> future : futures) {
                    HttpResponse<String> resp = future.get(30, TimeUnit.SECONDS);
                    assertThat(resp.statusCode())
                            .as("Round %d unexpected response: %s", round, resp.body())
                            .isIn(201, 409);
                    if (resp.statusCode() == 201) {
                        JsonNode data = json.readTree(resp.body()).get("data");
                        assertThat(data.get("idempotentReplay").asBoolean()).isFalse();
                        createdCount++;
                    } else {
                        assertThat(resp.body()).contains(CommercialDecisionSnapshotService.IDEMPOTENCY_CONFLICT);
                        conflictCount++;
                    }
                }

                assertThat(createdCount).isEqualTo(1);
                assertThat(conflictCount).isEqualTo(threads - 1);

                Integer rowCount = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM pricing.commercial_decision_snapshots WHERE tenant_id = ? AND idempotency_key = ?",
                        Integer.class, TENANT_A, key);
                assertThat(rowCount).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertSqlState42501(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("42501"));
    }

    private static String findSqlState(Throwable ex) {
        Throwable curr = ex;
        while (curr != null) {
            if (curr instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
            curr = curr.getCause();
        }
        return null;
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'pricing' AND table_name = ?",
                Integer.class, tableName);
        return count != null && count == 1;
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = ?",
                Integer.class, version);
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
