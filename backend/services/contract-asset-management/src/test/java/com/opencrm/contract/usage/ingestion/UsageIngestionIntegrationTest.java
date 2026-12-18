package com.opencrm.contract.usage.ingestion;

import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * DRG-557 / DRG-470 PostgreSQL 16 Testcontainers integration suite covering:
 * <ul>
 *   <li>Full Spring Boot + Hibernate {@code ddl-auto=validate} + Flyway {@code V1_1..V1_30}</li>
 *   <li>Capacity meter creation, duplicate {@code 409 METER_CODE_EXISTS}, and tenant listing</li>
 *   <li>Idempotent usage ingestion ({@code 201} create, {@code 200} replay with zero duplicate rows &amp; zero outbox rows),
 *       {@code 409 IDEMPOTENCY_CONFLICT}, late-arrival measurement window preservation, period-overlap query, and cross-tenant isolation</li>
 *   <li>Flyway {@code V1_30} migrate -> manual rollback {@code db/rollback/V1_30__drop_usage_meter_tables.sql} -> re-migrate</li>
 * </ul>
 */
@Tag("integration")
@Testcontainers
@Import(TestJwtDecoderConfiguration.class)
@SpringBootTest(classes = ContractAssetManagementApplication.class, properties = {
        "spring.profiles.active=test",
        "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
        "spring.kafka.listener.auto-startup=false",
        "opencrm.erp-sync.enabled=false",
        "opencrm.subscription-ramp.enabled=false",
        "opencrm.outbox.relay.enabled=false"
})
@DisplayName("DRG-557/470 PostgreSQL 16 usage meter & idempotent ingestion IT + V1_30 rollback")
class UsageIngestionIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final UUID TENANT_A = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID TENANT_B = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.update("DELETE FROM outbox_events");
            jdbc.update("DELETE FROM usage_records");
            jdbc.update("DELETE FROM meter_definitions");
        });
    }

    @Test
    @DisplayName("full HTTP/JWT lifecycle: meters, idempotent replay, 409 conflict, late-arrival window preservation, period filtering, cross-tenant isolation")
    void endToEndMeterAndIdempotentIngestion() throws Exception {
        String adminA = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String adminB = TestTokens.user("admin-b", "Admin").tenant(TENANT_B.toString()).bearer();

        String meterPayload = """
                {
                  "metricCode": "API_CALLS",
                  "metricCategory": "API_CALL",
                  "displayName": "API Gateway Calls",
                  "unitOfMeasure": "CALL",
                  "lateArrivalGraceHours": 24,
                  "description": "Primary API usage meter"
                }
                """;

        // 1. Create meter in Tenant A -> 201; duplicate in Tenant A -> 409 METER_CODE_EXISTS
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(meterPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.data.metricCode").value("API_CALLS"));

        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(meterPayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(UsageIngestionService.METER_CODE_EXISTS));

        // Same metricCode in Tenant B -> 201 (isolated per tenant)
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(meterPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_B.toString()));

        // 2. Ingest usage in Tenant A -> 201 Created (late arrival: 2020 measurement window vs now)
        String usagePayload = """
                {
                  "idempotencyKey": "it-key-001",
                  "subscriptionId": "SUB-IT-1",
                  "contractId": "CTR-IT-1",
                  "metricCode": "API_CALLS",
                  "quantity": 500.25,
                  "windowStart": "2020-01-01T00:00:00Z",
                  "windowEnd": "2020-01-01T01:00:00Z",
                  "sourceSystem": "collector-v1",
                  "sourceReference": "batch-99"
                }
                """;

        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(usagePayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.replayed").value(false))
                .andExpect(jsonPath("$.data.lateArrival").value(true))
                .andExpect(jsonPath("$.data.windowStart").value("2020-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.data.windowEnd").value("2020-01-01T01:00:00Z"))
                .andExpect(jsonPath("$.data.unitOfMeasure").value("CALL"));

        // 3. Matching replay -> 200 OK, replayed=true, exact 1 DB row, exact 1 UsageIngested outbox row (zero duplicate on replay)
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(usagePayload.replace("500.25", "500.2500")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.replayed").value(true));

        Integer countA = jdbc.queryForObject(
                "SELECT count(*) FROM usage_records WHERE tenant_id = ?", Integer.class, TENANT_A);
        Integer outboxCount = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = 'cpq.contract.usage.ingested' AND payload LIKE '%\"UsageIngested\"%'",
                Integer.class);
        assertThat(countA).isEqualTo(1);
        assertThat(outboxCount).isEqualTo(1);

        // 4. Same idempotencyKey with mutated quantity -> 409 IDEMPOTENCY_CONFLICT
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(usagePayload.replace("500.25", "999.00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(UsageIngestionService.IDEMPOTENCY_CONFLICT));

        // 5. Same idempotencyKey in Tenant B succeeds independently (tenant-scoped UNIQUE)
        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(usagePayload.replace("500.25", "77.00")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.tenantId").value(TENANT_B.toString()))
                .andExpect(jsonPath("$.data.quantity").value(77.0));

        // 6. Query with period-overlap bounds returns Tenant A's record only (never Tenant B's)
        mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH
                        + "?subscriptionId=SUB-IT-1&metricCode=API_CALLS&from=2020-01-01T00:30:00Z&to=2020-01-02T00:00:00Z")
                        .header(HttpHeaders.AUTHORIZATION, adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.data[0].quantity").value(500.25));

        // Outside window returns empty list
        mvc.perform(get(UsageIngestionController.USAGE_RECORDS_PATH
                        + "?subscriptionId=SUB-IT-1&metricCode=API_CALLS&from=2025-01-01T00:00:00Z&to=2025-01-02T00:00:00Z")
                        .header(HttpHeaders.AUTHORIZATION, adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        // Non-UUID tid -> 403 TENANT_REQUIRED
        String badTid = TestTokens.user("admin-bad", "Admin").tenant("not-a-uuid").bearer();
        mvc.perform(get(UsageIngestionController.METERS_PATH).header(HttpHeaders.AUTHORIZATION, badTid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(UsageIngestionService.TENANT_REQUIRED_CODE));
    }

    @Test
    @DisplayName("Flyway V1_30 migrates cleanly, manual rollback V1_30 drops tables & history row without CASCADE, and re-migrates cleanly")
    void flywayV130MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v130_rollback_it");
            stmt.execute("CREATE DATABASE cam_v130_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v130_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        Flyway flyway = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.30")
                .load();

        // 1. Migrate V1_1..V1_30
        flyway.migrate();
        assertThat(tableExists(rollbackJdbc, "meter_definitions")).isTrue();
        assertThat(tableExists(rollbackJdbc, "usage_records")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.30")).isEqualTo(1);

        // 2. Execute manual rollback script without CASCADE
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_30__drop_usage_meter_tables.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(tableExists(rollbackJdbc, "usage_records")).isFalse();
        assertThat(tableExists(rollbackJdbc, "meter_definitions")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.30")).isZero();

        // 3. Re-migrate V1_30 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.30")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "meter_definitions")).isTrue();
        assertThat(tableExists(rollbackJdbc, "usage_records")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.30")).isEqualTo(1);
    }

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'contract' AND table_name = ?
                )
                """, Boolean.class, table);
        return Boolean.TRUE.equals(exists);
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }
}
