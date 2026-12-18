package com.opencrm.contract.usage.provenance;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.usage.ingestion.CreateMeterDefinitionRequest;
import com.opencrm.contract.usage.ingestion.IngestUsageRequest;
import com.opencrm.contract.usage.ingestion.MeterCategory;
import com.opencrm.contract.usage.ingestion.UsageIngestionService;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 19 DRG-570 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Hibernate {@code ddl-auto=validate} against Flyway {@code V1_1..V1_35}</li>
 *   <li>Attestation, freeze SHA-256 immutability (SQLSTATE 42501 trigger on snapshot &amp; readings),
 *       and post-freeze dispute ({@code CREDIT_NOTE_PROPOSED}, {@code writesSnapshot=false},
 *       {@code reopensSnapshot=false}, {@code applied=false}) leaving frozen hash &amp; ATTESTED untouched</li>
 *   <li>Pre-freeze dispute isolating only the affected snapshot while unrelated snapshots freeze cleanly</li>
 *   <li>{@code CORRECTED} superseding reading without mutating prior quantity or digest</li>
 *   <li>Flyway {@code V1_35} migrate -> manual non-CASCADE rollback -> re-migrate on an isolated DB</li>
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
@DisplayName("Wave 19 DRG-570 PostgreSQL 16 meter provenance, frozen snapshot immutability, disputes, and V1_35 rollback IT")
class MeterProvenanceIntegrationTest {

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
    private static final Instant W_START = Instant.parse("2026-05-01T00:00:00Z");
    private static final Instant W_END = Instant.parse("2026-06-01T00:00:00Z");

    @Autowired WebApplicationContext context;
    @Autowired UsageIngestionService ingestionService;
    @Autowired JdbcTemplate jdbc;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
    }

    @Test
    @DisplayName("attest -> freeze -> post-freeze dispute + SQLSTATE 42501 trigger + dispute isolation + CORRECTED superseding row")
    void endToEndProvenanceFreezeDisputeAndCorrection() throws Exception {
        String metricCode = "CORE_570_" + UUID.randomUUID().toString().substring(0, 6);
        ingestionService.createMeter(TENANT_A, "admin-seed", new CreateMeterDefinitionRequest(
                metricCode, MeterCategory.CORE, "DRG-570 Core Meter", "CORE", 24, Boolean.TRUE, "IT meter"));

        UUID contractId = UUID.randomUUID();
        UUID readingA = ingestionService.ingest(TENANT_A, "ingester-1", new IngestUsageRequest(
                "idem-a-" + UUID.randomUUID(), "SUB-A", contractId.toString(), metricCode,
                new BigDecimal("100.0000"), "CORE", W_START, W_END, "licence-server", "log-a", Boolean.FALSE)).record().id();
        UUID readingB = ingestionService.ingest(TENANT_A, "ingester-1", new IngestUsageRequest(
                "idem-b-" + UUID.randomUUID(), "SUB-B", contractId.toString(), metricCode,
                new BigDecimal("200.0000"), "CORE", W_START, W_END, "licence-server", "log-b", Boolean.FALSE)).record().id();
        UUID readingC = ingestionService.ingest(TENANT_A, "ingester-1", new IngestUsageRequest(
                "idem-c-" + UUID.randomUUID(), "SUB-C", contractId.toString(), metricCode,
                new BigDecimal("50.0000"), "CORE", W_START, W_END, "licence-server", "log-c", Boolean.FALSE)).record().id();

        String admin = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String rep = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String base = "/api/v1/contracts/usage-provenance";

        // 1. Create snapshot for readingA while PROVISIONAL -> freeze refused 422 READING_NOT_ATTESTED
        MvcResult snapARes = mvc.perform(post(base + "/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "subscriptionId": "SUB-A",
                                  "metricCode": "%s",
                                  "windowStart": "2026-05-01T00:00:00Z",
                                  "windowEnd": "2026-06-01T00:00:00Z",
                                  "policyVersion": "trueup-v1",
                                  "usageRecordIds": ["%s"]
                                }
                                """.formatted(contractId, metricCode, readingA)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andReturn();
        UUID snapAId = UUID.fromString(JsonPath.read(snapARes.getResponse().getContentAsString(), "$.data.id"));

        mvc.perform(post(base + "/snapshots/" + snapAId + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value("READING_NOT_ATTESTED"));

        // 2. Attest readingA -> freeze succeeds with 64-hex contentHash
        mvc.perform(post(base + "/readings/" + readingA + "/attest")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attestationMethod\":\"AUDIT_VERIFIED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.readingStatus").value("ATTESTED"));

        MvcResult frozenARes = mvc.perform(post(base + "/snapshots/" + snapAId + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FROZEN"))
                .andReturn();
        String frozenHashA = JsonPath.read(frozenARes.getResponse().getContentAsString(), "$.data.contentHash");
        assertThat(frozenHashA).matches("^[0-9a-f]{64}$");

        // 3. Direct SQL UPDATE/DELETE on frozen snapshot & its readings rejected with SQLSTATE 42501
        assertSqlState42501(() -> jdbc.update(
                "UPDATE trueup_meter_snapshots SET status = 'OPEN', content_hash = NULL, frozen_at = NULL, frozen_by = NULL WHERE id = ?",
                snapAId));
        assertSqlState42501(() -> jdbc.update(
                "DELETE FROM trueup_meter_snapshots WHERE id = ?", snapAId));
        assertSqlState42501(() -> jdbc.update(
                "UPDATE trueup_meter_snapshot_readings SET pinned_status = 'DISPUTED' WHERE snapshot_id = ?", snapAId));
        assertSqlState42501(() -> jdbc.update(
                "DELETE FROM trueup_meter_snapshot_readings WHERE snapshot_id = ?", snapAId));

        // 4. Post-freeze dispute on readingA -> CREDIT_NOTE_PROPOSED beside frozen snapshot; hash & ATTESTED untouched
        mvc.perform(post(base + "/disputes")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"usageRecordId":"%s","snapshotId":"%s","reason":"Customer disputes post-freeze peak"}
                                """.formatted(readingA, snapAId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.postFreeze").value(true))
                .andExpect(jsonPath("$.data.status").value("CREDIT_NOTE_PROPOSED"))
                .andExpect(jsonPath("$.data.writesSnapshot").value(false))
                .andExpect(jsonPath("$.data.reopensSnapshot").value(false))
                .andExpect(jsonPath("$.data.applied").value(false));

        mvc.perform(get(base + "/snapshots/" + snapAId).header(HttpHeaders.AUTHORIZATION, rep))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FROZEN"))
                .andExpect(jsonPath("$.data.contentHash").value(frozenHashA))
                .andExpect(jsonPath("$.data.readings[0].pinnedStatus").value("ATTESTED"));

        // 5. Pre-freeze dispute on readingB blocks ONLY snapshotB; unrelated readingC/snapshotC freezes cleanly
        mvc.perform(post(base + "/disputes")
                        .header(HttpHeaders.AUTHORIZATION, rep)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"usageRecordId":"%s","reason":"Pre-freeze meter glitch"}
                                """.formatted(readingB)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.postFreeze").value(false))
                .andExpect(jsonPath("$.data.status").value("OPEN"));

        MvcResult snapBRes = mvc.perform(post(base + "/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "subscriptionId": "SUB-B",
                                  "metricCode": "%s",
                                  "windowStart": "2026-05-01T00:00:00Z",
                                  "windowEnd": "2026-06-01T00:00:00Z",
                                  "policyVersion": "trueup-v1",
                                  "usageRecordIds": ["%s"]
                                }
                                """.formatted(contractId, metricCode, readingB)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID snapBId = UUID.fromString(JsonPath.read(snapBRes.getResponse().getContentAsString(), "$.data.id"));

        mvc.perform(post(base + "/snapshots/" + snapBId + "/freeze").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("READING_DISPUTED"));

        // Unrelated readingC corrects (without mutating prior row), attests superseding row, and freezes cleanly
        String priorDigestC = jdbc.queryForObject(
                "SELECT payload_digest FROM usage_records WHERE id = ?", String.class, readingC);

        MvcResult corrRes = mvc.perform(post(base + "/readings/" + readingC + "/correct")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"idempotencyKey":"corr-c-%s","quantity":55.0000,"sourceKind":"LICENCE_SERVER_LOG"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.priorReading.readingStatus").value("CORRECTED"))
                .andExpect(jsonPath("$.data.priorReading.quantity").value(50.0))
                .andExpect(jsonPath("$.data.priorReading.payloadDigest").value(priorDigestC))
                .andExpect(jsonPath("$.data.supersedingReading.supersedesRecordId").value(readingC.toString()))
                .andExpect(jsonPath("$.data.supersedingReading.readingStatus").value("PROVISIONAL"))
                .andReturn();
        UUID supersedingC = UUID.fromString(
                JsonPath.read(corrRes.getResponse().getContentAsString(), "$.data.supersedingReading.id"));

        mvc.perform(post(base + "/readings/" + supersedingC + "/attest")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"attestationMethod\":\"AUDIT_VERIFIED\"}"))
                .andExpect(status().isOk());

        MvcResult snapCRes = mvc.perform(post(base + "/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "contractId": "%s",
                                  "subscriptionId": "SUB-C",
                                  "metricCode": "%s",
                                  "windowStart": "2026-05-01T00:00:00Z",
                                  "windowEnd": "2026-06-01T00:00:00Z",
                                  "policyVersion": "trueup-v1",
                                  "usageRecordIds": ["%s"]
                                }
                                """.formatted(contractId, metricCode, supersedingC)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID snapCId = UUID.fromString(JsonPath.read(snapCRes.getResponse().getContentAsString(), "$.data.id"));

        mvc.perform(post(base + "/snapshots/" + snapCId + "/freeze").header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FROZEN"));
    }

    @Test
    @DisplayName("Flyway V1_35 migrates cleanly, manual non-CASCADE rollback removes version 1.35, and re-migrates cleanly")
    void flywayV135MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v135_rollback_it");
            stmt.execute("CREATE DATABASE cam_v135_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v135_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_35
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.35")
                .load()
                .migrate();

        assertThat(columnExists(rollbackJdbc, "usage_records", "reading_status")).isTrue();
        assertThat(columnExists(rollbackJdbc, "usage_records", "supersedes_record_id")).isTrue();
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshots")).isTrue();
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshot_readings")).isTrue();
        assertThat(tableExists(rollbackJdbc, "meter_reading_disputes")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.35")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.34")).isEqualTo(1);

        // 2. Execute manual V1_35 non-CASCADE rollback
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_35__revert_meter_provenance_and_frozen_snapshots.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(columnExists(rollbackJdbc, "usage_records", "reading_status")).isFalse();
        assertThat(columnExists(rollbackJdbc, "usage_records", "supersedes_record_id")).isFalse();
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshots")).isFalse();
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshot_readings")).isFalse();
        assertThat(tableExists(rollbackJdbc, "meter_reading_disputes")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.35")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.34")).isEqualTo(1);

        // 3. Re-migrate V1_35 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.35")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshots")).isTrue();
        assertThat(tableExists(rollbackJdbc, "trueup_meter_snapshot_readings")).isTrue();
        assertThat(tableExists(rollbackJdbc, "meter_reading_disputes")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.35")).isEqualTo(1);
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

    private static boolean columnExists(JdbcTemplate jdbc, String table, String column) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = 'contract' AND table_name = ? AND column_name = ?
                )
                """, Boolean.class, table, column);
        return Boolean.TRUE.equals(exists);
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
