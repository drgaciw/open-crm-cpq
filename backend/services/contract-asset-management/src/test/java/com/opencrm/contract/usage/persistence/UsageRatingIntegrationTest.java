package com.opencrm.contract.usage.persistence;

import com.jayway.jsonpath.JsonPath;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.ChainIntegrityResult;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.usage.ingestion.UsageIngestionController;
import com.opencrm.contract.usage.rating.UsageRatingException;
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
import org.springframework.test.web.servlet.MvcResult;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Wave 10 end-to-end PostgreSQL 16 integration suite verifying:
 * <ul>
 *   <li>Full Spring Boot + {@code com.opencrm:audit} auto-configuration + Hibernate {@code ddl-auto=validate} + Flyway {@code V1_1..V1_31}</li>
 *   <li>Ingest -> {@code UsageIngested} v1 outbox -> Rate -> {@code UsageRated} v1 outbox + {@code rated_usage_periods} + BC-20 {@code audit_entries}</li>
 *   <li>Frozen period {@code 409 PERIOD_FROZEN}, DRG-569 true-up persistence + hash-chained BC-20 audit, commercial summary &amp; cross-tenant {@code 404}</li>
 *   <li>{@link AuditTrailService#verifyChainIntegrity()} intact &amp; PostgreSQL append-only trigger rejecting {@code UPDATE}/{@code DELETE} on {@code audit_entries}</li>
 *   <li>Flyway {@code V1_31} migrate -> non-CASCADE manual rollback -> re-migrate</li>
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
@DisplayName("Wave 10 PostgreSQL 16 end-to-end usage rating, true-up, outbox, BC-20 audit chain, and V1_31 rollback IT")
class UsageRatingIntegrationTest {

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
    @Autowired AuditTrailService auditTrailService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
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
    @DisplayName("full ingest -> UsageIngested outbox -> rate -> UsageRated outbox + BC-20 audit -> 409 PERIOD_FROZEN -> true-up -> summary -> trigger immutability")
    void endToEndIngestRateTrueUpAuditAndTriggers() throws Exception {
        String adminA = TestTokens.user("admin-a", "Admin").tenant(TENANT_A.toString()).bearer();
        String userA = TestTokens.user("rep-a", "CPQ.User").tenant(TENANT_A.toString()).bearer();
        String userB = TestTokens.user("rep-b", "CPQ.User").tenant(TENANT_B.toString()).bearer();

        // 1. Register meter & ingest two usage readings in Tenant A
        mvc.perform(post(UsageIngestionController.METERS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "metricCode": "API_CALLS",
                                  "metricCategory": "API_CALL",
                                  "displayName": "API Calls",
                                  "unitOfMeasure": "CALL",
                                  "lateArrivalGraceHours": 24
                                }
                                """))
                .andExpect(status().isCreated());

        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idempotencyKey": "w10-ingest-1",
                                  "subscriptionId": "SUB-W10-1",
                                  "contractId": "11111111-1111-4111-8111-111111111111",
                                  "metricCode": "API_CALLS",
                                  "quantity": 120.0000,
                                  "windowStart": "2026-06-16T00:00:00Z",
                                  "windowEnd": "2026-06-30T23:59:59Z",
                                  "sourceSystem": "collector"
                                }
                                """))
                .andExpect(status().isCreated());

        mvc.perform(post(UsageIngestionController.USAGE_RECORDS_PATH)
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idempotencyKey": "w10-ingest-2",
                                  "subscriptionId": "SUB-W10-1",
                                  "contractId": "11111111-1111-4111-8111-111111111111",
                                  "metricCode": "API_CALLS",
                                  "quantity": 80.0000,
                                  "windowStart": "2026-06-01T00:00:00Z",
                                  "windowEnd": "2026-06-16T00:00:00Z",
                                  "sourceSystem": "collector"
                                }
                                """))
                .andExpect(status().isCreated());

        Integer ingestedOutbox = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = ? AND payload LIKE '%\"UsageIngested\"%'",
                Integer.class, KafkaTopics.USAGE_INGESTED);
        assertThat(ingestedOutbox).isEqualTo(2);

        // 2. Rate June 2026 billing period -> 201 Created, UsageRated outbox row, BC-20 audit entry
        String ratePayload = """
                {
                  "subscriptionId": "SUB-W10-1",
                  "contractId": "11111111-1111-4111-8111-111111111111",
                  "billingPeriodStart": "2026-06-01",
                  "billingPeriodEnd": "2026-06-30",
                  "includeLateArrivals": true,
                  "schedule": {
                    "rateScheduleUuid": "sched-w10-1",
                    "rateScheduleVersion": 1,
                    "metricCode": "API_CALLS",
                    "currencyCode": "USD",
                    "tierModel": "GRADUATED",
                    "tiers": [
                      {"tierOrder": 1, "lowerBound": 0, "upperBound": 100, "unitRate": 1.0000, "flatFee": 0.00},
                      {"tierOrder": 2, "lowerBound": 100, "upperBound": null, "unitRate": 0.5000, "flatFee": 0.00}
                    ]
                  }
                }
                """;
        MvcResult rateResult = mvc.perform(post(UsageRatingController.BASE_PATH + "/rate")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ratePayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.totalQuantity").value(200.0))
                .andExpect(jsonPath("$.data.ratedAmount").value(150.0))
                .andExpect(jsonPath("$.data.frozen").value(true))
                .andExpect(jsonPath("$.data.auditEntryHash").isNotEmpty())
                .andReturn();

        String ratedId = JsonPath.read(rateResult.getResponse().getContentAsString(), "$.data.id");
        String ratedAuditHash = JsonPath.read(rateResult.getResponse().getContentAsString(), "$.data.auditEntryHash");

        Integer ratedOutbox = jdbc.queryForObject(
                "SELECT count(*) FROM outbox_events WHERE topic = ? AND payload LIKE '%\"UsageRated\"%'",
                Integer.class, KafkaTopics.USAGE_RATED);
        assertThat(ratedOutbox).isEqualTo(1);

        // 3. Re-rating the same frozen period fails closed with 409 PERIOD_FROZEN
        mvc.perform(post(UsageRatingController.BASE_PATH + "/rate")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ratePayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(UsageRatingException.PERIOD_FROZEN));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rated_usage_periods", Integer.class)).isEqualTo(1);

        // 4. Evaluate capacity true-up from an attested frozen snapshot
        String snapshotId = freezeW10Snapshot(adminA);
        MvcResult trueUpResult = mvc.perform(post(UsageRatingController.BASE_PATH + "/true-up")
                        .header(HttpHeaders.AUTHORIZATION, adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "subscriptionId": "SUB-W10-1",
                                  "contractId": "11111111-1111-4111-8111-111111111111",
                                  "metricCode": "API_CALLS",
                                  "currencyCode": "USD",
                                  "contractedEntitlement": 100,
                                  "assessmentDate": "2026-07-01",
                                  "snapshotId": "%s",
                                  "candidatePolicies": [
                                    {
                                      "policyId": "33333333-3333-4333-8333-333333333333",
                                      "policyVersion": 1,
                                      "scope": "AGREEMENT",
                                      "aggregation": "PEAK",
                                      "measurementWindowMonths": 9,
                                      "tolerancePct": 0,
                                      "packSize": 10,
                                      "overageUnitRate": 5.0000,
                                      "backdatingRule": "NONE",
                                      "trueDownRule": "NEVER"
                                    }
                                  ]
                                }
                                """.formatted(snapshotId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.outcome").value("TRUE_UP_REQUIRED"))
                .andExpect(jsonPath("$.data.snapshotId").value(snapshotId))
                .andExpect(jsonPath("$.data.measuredUsage").value(120.0))
                .andExpect(jsonPath("$.data.roundedOverageUnits").value(20.0))
                .andExpect(jsonPath("$.data.trueUpAmount").value(100.0))
                .andExpect(jsonPath("$.data.auditEntryHash").isNotEmpty())
                .andReturn();

        String trueUpAuditHash = JsonPath.read(trueUpResult.getResponse().getContentAsString(), "$.data.auditEntryHash");
        assertThat(trueUpAuditHash).isNotEqualTo(ratedAuditHash);

        // 5. Commercial role reads summary & rated period in Tenant A; Tenant B gets 404 & empty summary
        mvc.perform(get(UsageRatingController.BASE_PATH + "/summary?subscriptionId=SUB-W10-1&metricCode=API_CALLS")
                        .header(HttpHeaders.AUTHORIZATION, userA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ingestedRecordCount").value(2))
                .andExpect(jsonPath("$.data.totalIngestedQuantity").value(200.0))
                .andExpect(jsonPath("$.data.ratedPeriods.length()").value(1))
                .andExpect(jsonPath("$.data.trueUpAssessments.length()").value(1));

        mvc.perform(get(UsageRatingController.BASE_PATH + "/rated/" + ratedId)
                        .header(HttpHeaders.AUTHORIZATION, userA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(ratedId));

        mvc.perform(get(UsageRatingController.BASE_PATH + "/rated/" + ratedId)
                        .header(HttpHeaders.AUTHORIZATION, userB))
                .andExpect(status().isNotFound());

        mvc.perform(get(UsageRatingController.BASE_PATH + "/summary?subscriptionId=SUB-W10-1")
                        .header(HttpHeaders.AUTHORIZATION, userB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ingestedRecordCount").value(0))
                .andExpect(jsonPath("$.data.ratedPeriods").isEmpty());

        // 6. BC-20 AuditTrailService hash-chain integrity check
        ChainIntegrityResult integrity = auditTrailService.verifyChainIntegrity();
        assertThat(integrity.intact()).as("audit chain intact: " + integrity.reason()).isTrue();
        assertThat(integrity.entriesChecked()).isGreaterThanOrEqualTo(2L);

        // 7. PostgreSQL append-only triggers reject UPDATE and DELETE on audit_entries
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_entries SET details = 'tampered'"))
                .satisfies(ex -> assertThat(rootMessage(ex)).contains("audit_entries is append-only"));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_entries"))
                .satisfies(ex -> assertThat(rootMessage(ex)).contains("audit_entries is append-only"));
    }

    @Test
    @DisplayName("Flyway V1_31 migrates cleanly, manual rollback V1_31 drops triggers/function/tables & history row without CASCADE, and re-migrates cleanly")
    void flywayV131MigrateRollbackRemigrate() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try (Connection conn = adminDs.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS cam_v131_rollback_it");
            stmt.execute("CREATE DATABASE cam_v131_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v131_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate V1_1..V1_31
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.31")
                .load()
                .migrate();

        assertThat(tableExists(rollbackJdbc, "rated_usage_periods")).isTrue();
        assertThat(tableExists(rollbackJdbc, "capacity_trueup_assessments")).isTrue();
        assertThat(tableExists(rollbackJdbc, "audit_entries")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.31")).isEqualTo(1);

        // 2. Execute manual rollback without CASCADE
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_31__drop_rated_usage_and_trueup_tables.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(tableExists(rollbackJdbc, "rated_usage_periods")).isFalse();
        assertThat(tableExists(rollbackJdbc, "capacity_trueup_assessments")).isFalse();
        assertThat(tableExists(rollbackJdbc, "audit_entries")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.31")).isZero();

        // 3. Re-migrate V1_31 cleanly
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.31")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(tableExists(rollbackJdbc, "rated_usage_periods")).isTrue();
        assertThat(tableExists(rollbackJdbc, "capacity_trueup_assessments")).isTrue();
        assertThat(tableExists(rollbackJdbc, "audit_entries")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.31")).isEqualTo(1);
    }

    private String freezeW10Snapshot(String admin) throws Exception {
        List<UUID> readingIds = jdbc.query(
                "SELECT id FROM usage_records WHERE subscription_id = ? ORDER BY window_start",
                (rs, row) -> rs.getObject(1, UUID.class), "SUB-W10-1");
        for (UUID readingId : readingIds) {
            mvc.perform(post("/api/v1/contracts/usage-provenance/readings/" + readingId + "/attest")
                            .header(HttpHeaders.AUTHORIZATION, admin)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"attestationMethod\":\"MANUAL_AUDIT_SIGN_OFF\"}"))
                    .andExpect(status().isOk());
        }
        String ids = readingIds.stream().map(id -> "\"" + id + "\"").reduce((a, b) -> a + "," + b).orElse("");
        MvcResult created = mvc.perform(post("/api/v1/contracts/usage-provenance/snapshots")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"contractId":"11111111-1111-4111-8111-111111111111","subscriptionId":"SUB-W10-1",
                                 "metricCode":"API_CALLS","windowStart":"2026-06-01T00:00:00Z",
                                 "windowEnd":"2026-06-30T23:59:59Z","policyVersion":"1","usageRecordIds":[%s]}
                                """.formatted(ids)))
                .andExpect(status().isCreated())
                .andReturn();
        String snapshotId = JsonPath.read(created.getResponse().getContentAsString(), "$.data.id");
        mvc.perform(post("/api/v1/contracts/usage-provenance/snapshots/" + snapshotId + "/freeze")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk());
        return snapshotId;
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

    private static String rootMessage(Throwable ex) {
        Throwable curr = ex;
        while (curr.getCause() != null && curr.getCause() != curr) {
            curr = curr.getCause();
        }
        return curr.getMessage() == null ? "" : curr.getMessage();
    }
}
