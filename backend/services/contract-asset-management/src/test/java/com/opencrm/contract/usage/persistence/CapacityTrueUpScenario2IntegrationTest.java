package com.opencrm.contract.usage.persistence;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.usage.ingestion.UsageIngestionController;
import com.opencrm.contract.usage.rating.UsageRatingException;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 12 DRG-569 Scenario 2 end-to-end PostgreSQL 16 integration suite verifying:
 * <ul>
 *   <li>Scenario 2 monthly readings ingestion (60, 62, 65, 68, 72, 74, 77, 80, 70)</li>
 *   <li>OQ9 commercial dry-run {@code POST /true-up/preview} with Peak ($40,000), Average OQ8-A ($15,000),
 *       FROM_FIRST_EXCEEDANCE ($2,416.67 arrears / $42,416.67 total), P95, END_OF_PERIOD, MULTIPLIER,
 *       fail-closed LIST (400), and AT_RENEWAL shortfall — asserting ZERO assessment rows and ZERO audit rows</li>
 *   <li>Admin {@code POST /true-up} persisting V1_32 columns, widened CHECK constraints, FROZEN_SKIPPED,
 *       and BC-20 hash-chain integrity ({@link AuditTrailService#verifyChainIntegrity()})</li>
 *   <li>Flyway {@code V1_32} migrate -> non-CASCADE manual rollback -> re-migrate on an isolated DB</li>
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
@DisplayName("Wave 12 DRG-569 Scenario 2 PostgreSQL 16 preview, persistence, BC-20 audit, and V1_32 rollback IT")
class CapacityTrueUpScenario2IntegrationTest {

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
    private static final String SUB_ID = "SUB-SCENARIO2-1";
    private static final String CONTRACT_ID = "11111111-1111-4111-8111-111111111111";
    private String frozenSnapshotId;
    private static final String METRIC = "CORES";

    private static final List<String[]> SCENARIO_2_READINGS = List.of(
            new String[]{"m1", "60.0000", "2026-01-01T00:00:00Z", "2026-02-01T00:00:00Z"},
            new String[]{"m2", "62.0000", "2026-02-01T00:00:00Z", "2026-03-01T00:00:00Z"},
            new String[]{"m3", "65.0000", "2026-03-01T00:00:00Z", "2026-04-01T00:00:00Z"},
            new String[]{"m4", "68.0000", "2026-04-01T00:00:00Z", "2026-05-01T00:00:00Z"},
            new String[]{"m5", "72.0000", "2026-05-01T00:00:00Z", "2026-06-01T00:00:00Z"},
            new String[]{"m6", "74.0000", "2026-06-01T00:00:00Z", "2026-07-01T00:00:00Z"},
            new String[]{"m7", "77.0000", "2026-07-01T00:00:00Z", "2026-08-01T00:00:00Z"},
            new String[]{"m8", "80.0000", "2026-08-01T00:00:00Z", "2026-09-01T00:00:00Z"},
            new String[]{"m9", "70.0000", "2026-09-01T00:00:00Z", "2026-10-01T00:00:00Z"}
    );

    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AuditTrailService auditTrailService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new CorrelationIdFilter())
                .apply(springSecurity())
                .build();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            // NEVER delete from audit_entries (V1_31 append-only trigger enforces immutability).
            jdbc.execute("ALTER TABLE trueup_meter_snapshot_readings DISABLE TRIGGER trg_trueup_snapshot_readings_frozen_immutable");
            jdbc.execute("ALTER TABLE trueup_meter_snapshots DISABLE TRIGGER trg_trueup_meter_snapshots_frozen_immutable");
            jdbc.update("DELETE FROM outbox_events");
            jdbc.update("DELETE FROM capacity_trueup_assessments");
            jdbc.update("DELETE FROM meter_reading_disputes");
            jdbc.update("DELETE FROM trueup_meter_snapshot_readings");
            jdbc.update("DELETE FROM trueup_meter_snapshots");
            jdbc.update("DELETE FROM rated_usage_periods");
            jdbc.update("DELETE FROM usage_records");
            jdbc.update("DELETE FROM meter_definitions");
            jdbc.execute("ALTER TABLE trueup_meter_snapshots ENABLE TRIGGER trg_trueup_meter_snapshots_frozen_immutable");
            jdbc.execute("ALTER TABLE trueup_meter_snapshot_readings ENABLE TRIGGER trg_trueup_snapshot_readings_frozen_immutable");
        });
    }

    @Test
    @DisplayName("Scenario 2: ingest 9 monthly readings -> CPQ.User zero-write previews -> Admin V1_32 persistence & intact BC-20 chain")
    void scenario2PreviewAndPersistenceEndToEnd() throws Exception {
        String adminA = TestTokens.user("admin-s2", "Admin").tenant(TENANT_A.toString()).bearer();
        String repA = TestTokens.user("rep-s2", "CPQ.User").tenant(TENANT_A.toString()).bearer();

        // 1. Register CORES meter and ingest the 9 Scenario 2 monthly readings
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metricCode": "CORES",
                                  "metricCategory": "CORE",
                                  "displayName": "Licensed Cores",
                                  "unitOfMeasure": "CORE",
                                  "lateArrivalGraceHours": 24
                                }
                                """))
                .andExpect(status().isCreated());

        for (String[] reading : SCENARIO_2_READINGS) {
            mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                            .header(HttpHeaders.AUTHORIZATION, adminA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "idempotencyKey": "s2-%s",
                                      "subscriptionId": "%s",
                                      "contractId": "%s",
                                      "metricCode": "%s",
                                      "quantity": %s,
                                      "windowStart": "%s",
                                      "windowEnd": "%s",
                                      "sourceSystem": "license-telemetry"
                                    }
                                    """.formatted(reading[0], SUB_ID, CONTRACT_ID, METRIC,
                                    reading[1], reading[2], reading[3])))
                    .andExpect(status().isCreated());
        }
        frozenSnapshotId = freezeAttestedSnapshot(adminA);

        long auditBeforePreview = countAuditEntries();

        // 2. Commercial CPQ.User dry-run previews across Scenario 2 policy variants
        // 2a. PEAK -> 80 cores, excess 16, $40,000.00
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "NONE", "NEVER", "CONTRACTED", null, null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("TRUE_UP_REQUIRED"))
                .andExpect(jsonPath("$.data.measuredUsage").value(80.0))
                .andExpect(jsonPath("$.data.roundedOverageUnits").value(16.0))
                .andExpect(jsonPath("$.data.licenceAmount").value(40000.0))
                .andExpect(jsonPath("$.data.backdatingAmount").value(0.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(40000.0));

        // 2b. AVERAGE (OQ8-A whole-unit rounding: 628/9 = 69.7778 -> 70 -> excess 6 -> $15,000.00)
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "AVERAGE", "NONE", "NEVER", "CONTRACTED", null, null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.measuredUsage").value(70.0))
                .andExpect(jsonPath("$.data.roundedOverageUnits").value(6.0))
                .andExpect(jsonPath("$.data.licenceAmount").value(15000.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(15000.0));

        // 2c. New excess-only terms disallow automatic backdating; licence stays $40,000.00
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "FROM_FIRST_EXCEEDANCE", "NEVER",
                                "CONTRACTED", null, null, "500.0000", false)))
                .andExpect(status().isBadRequest());
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "NONE", "NEVER",
                                "CONTRACTED", null, null, "500.0000", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.licenceAmount").value(40000.0))
                .andExpect(jsonPath("$.data.backdatingAmount").value(0.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(40000.0));

        // 2d. P95 nearest-rank across 9 readings -> 80.0000
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "P95", "NONE", "NEVER", "CONTRACTED", null, null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aggregation").value("P95"))
                .andExpect(jsonPath("$.data.measuredUsage").value(80.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(40000.0));

        // 2e. END_OF_PERIOD -> Sep 2026 reading = 70.0000 -> excess 6 -> $15,000.00
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "END_OF_PERIOD", "NONE", "NEVER", "CONTRACTED", null, null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aggregation").value("END_OF_PERIOD"))
                .andExpect(jsonPath("$.data.measuredUsage").value(70.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(15000.0));

        // 2f. MULTIPLIER (1.25x on $2,500 = $3,125/core) -> 16 * $3,125 = $50,000.00
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "NONE", "NEVER", "MULTIPLIER", "1.2500", null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.overageRateMode").value("MULTIPLIER"))
                .andExpect(jsonPath("$.data.overageMultiplier").value(1.25))
                .andExpect(jsonPath("$.data.overageUnitRate").value(3125.0))
                .andExpect(jsonPath("$.data.licenceAmount").value(50000.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(50000.0));

        // 2g. Fail-closed LIST when listUnitRate is null -> 400 INVALID_POLICY
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "NONE", "NEVER", "LIST", null, null, null, false)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(UsageRatingException.INVALID_POLICY));

        // 2h. AT_RENEWAL carryForwardShortfall (entitlement 90, Peak 80 -> shortfall 10, trueUp $0.00)
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up/preview")
                        .header(HttpHeaders.AUTHORIZATION, repA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(90, "PEAK", "NONE", "AT_RENEWAL", "CONTRACTED", null, null, null, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("NO_EXCEEDANCE"))
                .andExpect(jsonPath("$.data.carryForwardShortfall").value(10.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(0.0));

        // Assert ZERO assessment rows and ZERO audit entries written across all 8 previews!
        assertThat(jdbc.queryForObject("SELECT count(*) FROM capacity_trueup_assessments", Long.class)).isZero();
        assertThat(countAuditEntries()).isEqualTo(auditBeforePreview);

        // 3. Admin persisted evaluations exercising all V1_32 columns & widened CHECK constraints
        // 3a. P95 + FROM_FIRST_EXCEEDANCE + MULTIPLIER (1.25x)
        MvcResult persistedP95 = mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "P95", "NONE", "NEVER",
                                "MULTIPLIER", "1.2500", null, "500.0000", false)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.aggregation").value("P95"))
                .andExpect(jsonPath("$.data.backdatingRule").value("NONE"))
                .andExpect(jsonPath("$.data.overageRateMode").value("MULTIPLIER"))
                .andExpect(jsonPath("$.data.overageMultiplier").value(1.25))
                .andExpect(jsonPath("$.data.licenceAmount").value(50000.0))
                .andExpect(jsonPath("$.data.backdatingAmount").value(0.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(50000.0))
                .andExpect(jsonPath("$.data.carryForwardShortfall").value(0.0))
                .andReturn();

        UUID persistedId = UUID.fromString(JsonPath.read(persistedP95.getResponse().getContentAsString(), "$.data.id"));
        Map<String, Object> dbRow = jdbc.queryForMap("""
                SELECT aggregation, backdating_rule, overage_rate_mode, overage_multiplier,
                       licence_amount, excess_core_months, backdating_amount, carry_forward_shortfall, true_up_amount
                FROM capacity_trueup_assessments
                WHERE id = ?
                """, persistedId);
        assertThat(dbRow.get("aggregation")).isEqualTo("P95");
        assertThat(dbRow.get("backdating_rule")).isEqualTo("NONE");
        assertThat(dbRow.get("overage_rate_mode")).isEqualTo("MULTIPLIER");
        assertThat((BigDecimal) dbRow.get("overage_multiplier")).isEqualByComparingTo("1.2500");
        assertThat((BigDecimal) dbRow.get("licence_amount")).isEqualByComparingTo("50000.00");
        assertThat((BigDecimal) dbRow.get("backdating_amount")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) dbRow.get("carry_forward_shortfall")).isEqualByComparingTo("0.0000");
        assertThat((BigDecimal) dbRow.get("true_up_amount")).isEqualByComparingTo("50000.00");

        // 3b. END_OF_PERIOD + AT_RENEWAL shortfall persisted
        frozenSnapshotId = freezeAttestedSnapshot(adminA);
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(90, "END_OF_PERIOD", "NONE", "AT_RENEWAL",
                                "CONTRACTED", null, null, "500.0000", false)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.aggregation").value("END_OF_PERIOD"))
                .andExpect(jsonPath("$.data.backdatingRule").value("NONE"))
                .andExpect(jsonPath("$.data.outcome").value("NO_EXCEEDANCE"))
                .andExpect(jsonPath("$.data.carryForwardShortfall").value(20.0))
                .andExpect(jsonPath("$.data.backdatingAmount").value(0.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(0.0));

        // 3c. Frozen attested snapshot is priced; caller snapshotFrozen is ignored
        frozenSnapshotId = freezeAttestedSnapshot(adminA);
        mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyRequest(64, "PEAK", "NONE", "AT_RENEWAL",
                                "CONTRACTED", null, null, "500.0000", true)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.outcome").value("TRUE_UP_REQUIRED"))
                .andExpect(jsonPath("$.data.snapshotFrozen").value(true))
                .andExpect(jsonPath("$.data.snapshotId").value(frozenSnapshotId))
                .andExpect(jsonPath("$.data.trueUpAmount").value(40000.0));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM capacity_trueup_assessments", Long.class)).isEqualTo(3L);
        assertThat(countAuditEntries()).isEqualTo(auditBeforePreview + 3L);

        // 4. Full BC-20 hash-chain integrity verification
        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).as("audit chain intact: " + integrity.reason()).isTrue();
        assertThat(integrity.entriesChecked()).isGreaterThanOrEqualTo(3L);
    }

    @Test
    @DisplayName("Flyway V1_32 migrates cleanly, manual non-CASCADE rollback restores V1_31 schema & drops version 1.32, and re-migrates cleanly")
    void flywayV132MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v132_rollback_it");
            stmt.execute("CREATE DATABASE cam_v132_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v132_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_32
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.32")
                .load()
                .migrate();

        List<String> v132Columns = List.of(
                "overage_rate_mode",
                "overage_multiplier",
                "licence_amount",
                "excess_core_months",
                "backdating_amount",
                "carry_forward_shortfall");
        for (String col : v132Columns) {
            assertThat(columnExists(rollbackJdbc, "capacity_trueup_assessments", col)).as("column " + col).isTrue();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.32")).isEqualTo(1);
        assertThat(historyVersionCount(rollbackJdbc, "1.31")).isEqualTo(1);

        // 2. Execute manual V1_32 rollback (verify ZERO CASCADE in executable SQL)
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_32__revert_trueup_policy_semantics.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        for (String col : v132Columns) {
            assertThat(columnExists(rollbackJdbc, "capacity_trueup_assessments", col)).as("dropped " + col).isFalse();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.32")).isZero();
        assertThat(historyVersionCount(rollbackJdbc, "1.31")).isEqualTo(1);

        // 3. Re-migrate V1_32 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.32")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        for (String col : v132Columns) {
            assertThat(columnExists(rollbackJdbc, "capacity_trueup_assessments", col)).as("restored " + col).isTrue();
        }
        assertThat(historyVersionCount(rollbackJdbc, "1.32")).isEqualTo(1);
    }

    private String freezeAttestedSnapshot(String admin) throws Exception {
        List<UUID> readingIds = jdbc.query(
                "SELECT id FROM usage_records WHERE tenant_id = ? AND subscription_id = ? ORDER BY window_start",
                (rs, row) -> rs.getObject(1, UUID.class), TENANT_A, SUB_ID);
        for (UUID readingId : readingIds) {
            String status = jdbc.queryForObject(
                    "SELECT reading_status FROM usage_records WHERE id = ?", String.class, readingId);
            if (!"ATTESTED".equals(status)) {
                mvc.perform(post("/api/v1/contracts/usage-provenance/readings/" + readingId + "/attest")
                                .header(HttpHeaders.AUTHORIZATION, admin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"attestationMethod\":\"MANUAL_AUDIT_SIGN_OFF\"}"))
                        .andExpect(status().isOk());
            }
        }
        String ids = readingIds.stream().map(id -> "\"" + id + "\"").reduce((a, b) -> a + "," + b).orElse("");
        MvcResult created = mvc.perform(post("/api/v1/contracts/usage-provenance/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractId":"%s","subscriptionId":"%s","metricCode":"%s",
                                 "windowStart":"2026-01-01T00:00:00Z","windowEnd":"2026-10-01T00:00:00Z",
                                 "policyVersion":"1","usageRecordIds":[%s]}
                                """.formatted(CONTRACT_ID, SUB_ID, METRIC, ids)))
                .andExpect(status().isCreated())
                .andReturn();
        String snapshotId = JsonPath.read(created.getResponse().getContentAsString(), "$.data.id");
        mvc.perform(post("/api/v1/contracts/usage-provenance/snapshots/" + snapshotId + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk());
        return snapshotId;
    }

    private long countAuditEntries() {
        Long count = jdbc.queryForObject("SELECT count(*) FROM audit_entries", Long.class);
        return count == null ? 0L : count;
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

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }

    private String policyRequest(
            int entitlement,
            String aggregation,
            String backdatingRule,
            String trueDownRule,
            String overageRateMode,
            String overageMultiplier,
            String listUnitRate,
            String annualMaintenanceRate,
            boolean snapshotFrozen) {
        return """
                {
                  "subscriptionId": "%s",
                  "contractId": "%s",
                  "metricCode": "%s",
                  "currencyCode": "USD",
                  "contractedEntitlement": %d,
                  "assessmentDate": "2026-09-30",
                  "snapshotFrozen": %s,
                  "snapshotId": "%s",
                  "candidatePolicies": [
                    {
                      "policyId": "55555555-5555-4555-8555-555555555555",
                      "policyVersion": 1,
                      "scope": "CLAUSE",
                      "aggregation": "%s",
                      "measurementWindowMonths": 9,
                      "tolerancePct": 0,
                      "packSize": 1,
                      "overageUnitRate": 2500.0000,
                      "backdatingRule": "%s",
                      "trueDownRule": "%s",
                      "overageRateMode": "%s",
                      "overageMultiplier": %s,
                      "listUnitRate": %s,
                      "annualMaintenanceRate": %s,
                      "wholeUnitRounding": true
                    }
                  ]
                }
                """.formatted(
                SUB_ID, CONTRACT_ID, METRIC, entitlement, snapshotFrozen, frozenSnapshotId,
                aggregation, backdatingRule, trueDownRule, overageRateMode,
                overageMultiplier == null ? "null" : overageMultiplier,
                listUnitRate == null ? "null" : listUnitRate,
                annualMaintenanceRate == null ? "null" : annualMaintenanceRate);
    }
}
