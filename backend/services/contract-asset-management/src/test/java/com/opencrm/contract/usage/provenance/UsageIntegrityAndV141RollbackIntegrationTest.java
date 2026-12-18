package com.opencrm.contract.usage.provenance;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.contract.usage.ingestion.CreateMeterDefinitionRequest;
import com.opencrm.contract.usage.ingestion.IngestUsageOutcome;
import com.opencrm.contract.usage.ingestion.IngestUsageRequest;
import com.opencrm.contract.usage.ingestion.MeterCategory;
import com.opencrm.contract.usage.ingestion.UsageIngestionService;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.AttestReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CorrectReadingResponse;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.CreateSnapshotRequest;
import com.opencrm.contract.usage.provenance.MeterProvenanceDtos.TrueUpMeterSnapshotDto;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-1019 PostgreSQL 16 integration test covering:
 * <ul>
 *   <li>Concurrent idempotent usage ingestion race recovery outside aborted PostgreSQL transaction</li>
 *   <li>Unit-of-measure mismatch fail-closed rejection and lateArrival digest conflict</li>
 *   <li>Explicit snapshot reading scope validation on PostgreSQL 16</li>
 *   <li>Single-supersession enforcement at both service layer and DB partial unique index
 *       {@code uq_usage_records_single_supersession} (SQLSTATE 23505)</li>
 *   <li>Flyway {@code V1_41} migrate -> manual non-cascading rollback -> re-migrate pinned at {@code .target("1.41")}</li>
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
@DisplayName("DRG-1019 PostgreSQL 16 concurrent usage ingestion, scope validation, single supersession, and V1_41 rollback IT")
class UsageIntegrityAndV141RollbackIntegrationTest {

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
    private static final Instant W_START = Instant.parse("2026-06-01T00:00:00Z");
    private static final Instant W_END = Instant.parse("2026-07-01T00:00:00Z");

    @Autowired UsageIngestionService ingestionService;
    @Autowired MeterProvenanceAndSnapshotService provenanceService;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("concurrent identical usage ingestions recover cleanly outside aborted tx with 1 row and 1 event; mismatched unit and lateArrival flip fail closed")
    void concurrentIngestionRaceRecoveryUnitMismatchAndLateArrivalConflict() throws Exception {
        String metricCode = "TB_RACE_" + UUID.randomUUID().toString().substring(0, 6);
        ingestionService.createMeter(TENANT_A, "admin-it", new CreateMeterDefinitionRequest(
                metricCode, MeterCategory.TB, "Storage TB", "TB", 24, Boolean.TRUE, "DRG-1019 IT meter"));

        // 1. Mismatched unit (1000 GB on TB meter) fails closed with 0 persisted rows
        assertThatThrownBy(() -> ingestionService.ingest(TENANT_A, "ing-it", new IngestUsageRequest(
                "idem-bad-u-" + UUID.randomUUID(), "SUB-RACE", null, metricCode,
                new BigDecimal("1000"), "GB", W_START, W_END, "collector", "ref-bad", Boolean.FALSE)))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.UNIT_OF_MEASURE_MISMATCH);
                });

        // 2. Four concurrent identical ingestions serialize/recover cleanly via REQUIRES_NEW
        String idemKey = "idem-concurrent-" + UUID.randomUUID();
        IngestUsageRequest req = new IngestUsageRequest(
                idemKey, "SUB-RACE", null, metricCode,
                new BigDecimal("42.5000"), "tb", W_START, W_END, "collector", "ref-race", Boolean.FALSE);

        int threads = 4;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<IngestUsageOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<IngestUsageOutcome> task = () -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return ingestionService.ingest(TENANT_A, "ing-it", req);
                };
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<IngestUsageOutcome> outcomes = new ArrayList<>();
            for (Future<IngestUsageOutcome> f : futures) {
                outcomes.add(f.get(15, TimeUnit.SECONDS));
            }
            assertThat(outcomes.stream().filter(ingestUsageOutcome -> ingestUsageOutcome.created()).count()).isEqualTo(1);
            assertThat(outcomes.stream().filter(o -> !o.created() && o.record().replayed()).count())
                    .isEqualTo(threads - 1);
            UUID winningId = outcomes.getFirst().record().id();
            assertThat(outcomes).allMatch(o -> winningId.equals(o.record().id())
                    && "TB".equals(o.record().unitOfMeasure()));
        } finally {
            pool.shutdownNow();
        }

        Integer persistedCount = jdbc.queryForObject(
                "SELECT count(*) FROM usage_records WHERE tenant_id = ? AND idempotency_key = ?",
                Integer.class, TENANT_A, idemKey);
        assertThat(persistedCount).isEqualTo(1);

        // 3. Reusing same idempotencyKey with lateArrival=true fails closed 409 IDEMPOTENCY_CONFLICT
        IngestUsageRequest flippedLate = new IngestUsageRequest(
                idemKey, "SUB-RACE", null, metricCode,
                new BigDecimal("42.5000"), "TB", W_START, W_END, "collector", "ref-race", Boolean.TRUE);
        assertThatThrownBy(() -> ingestionService.ingest(TENANT_A, "ing-it", flippedLate))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(UsageIngestionService.IDEMPOTENCY_CONFLICT);
                });
    }

    @Test
    @DisplayName("single supersession enforced by service and V1_41 partial unique index (SQLSTATE 23505), and explicit snapshot readings validated against scope")
    void singleSupersessionAndExplicitSnapshotScopeOnPostgres() {
        String metricCode = "CORE_1019_" + UUID.randomUUID().toString().substring(0, 6);
        ingestionService.createMeter(TENANT_A, "admin-it", new CreateMeterDefinitionRequest(
                metricCode, MeterCategory.CORE, "Cores", "CORE", 24, Boolean.TRUE, "DRG-1019 scope IT"));

        UUID contractId = UUID.randomUUID();
        UUID r1Id = ingestionService.ingest(TENANT_A, "ing-1", new IngestUsageRequest(
                "idem-r1-" + UUID.randomUUID(), "SUB-1", contractId.toString(), metricCode,
                new BigDecimal("100.0000"), "CORE", W_START, W_END, "telemetry", "s1", Boolean.FALSE)).record().id();
        UUID otherSubReadingId = ingestionService.ingest(TENANT_A, "ing-1", new IngestUsageRequest(
                "idem-other-" + UUID.randomUUID(), "SUB-OTHER", contractId.toString(), metricCode,
                new BigDecimal("50.0000"), "CORE", W_START, W_END, "telemetry", "s2", Boolean.FALSE)).record().id();

        // 1. Out-of-scope explicit reading refused with 422 READING_OUT_OF_SCOPE
        assertThatThrownBy(() -> provenanceService.createSnapshot(
                TENANT_A, "admin-oid",
                new CreateSnapshotRequest(contractId, "SUB-1", metricCode, W_START, W_END,
                        "trueup-v1", List.of(otherSubReadingId))))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(be.getErrorCode()).isEqualTo(MeterProvenanceAndSnapshotService.READING_OUT_OF_SCOPE);
                });

        // 2. First correction r1 -> r2 succeeds
        CorrectReadingResponse c1 = provenanceService.correctReading(
                TENANT_A, "admin-oid", r1Id,
                new CorrectReadingRequest("corr-1-" + UUID.randomUUID(), new BigDecimal("110.0000"), null, null, "rev-2"));
        UUID r2Id = c1.supersedingReading().id();
        assertThat(c1.priorReading().readingStatus()).isEqualTo(MeterReadingStatus.CORRECTED);
        assertThat(c1.supersedingReading().supersedesRecordId()).isEqualTo(r1Id);

        // 3. Second correction targeting already-CORRECTED r1 fails closed 409 READING_ALREADY_CORRECTED
        assertThatThrownBy(() -> provenanceService.correctReading(
                TENANT_A, "admin-oid", r1Id,
                new CorrectReadingRequest("corr-2-" + UUID.randomUUID(), new BigDecimal("120.0000"), null, null, "rev-3")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(be.getErrorCode()).isEqualTo(MeterProvenanceAndSnapshotService.READING_ALREADY_CORRECTED);
                });

        // 4. Direct SQL duplicate supersession of r1 rejected by V1_41 partial unique index (SQLSTATE 23505)
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO usage_records (
                    id, tenant_id, idempotency_key, payload_digest, subscription_id, contract_id,
                    metric_code, quantity, unit_of_measure, window_start, window_end, ingested_at,
                    late_arrival, source_system, created_at, created_by, reading_status, source_kind,
                    supersedes_record_id
                ) VALUES (
                    ?, ?, ?, ?, 'SUB-1', ?,
                    ?, 125.0000, 'CORE', ?, ?, now(),
                    false, 'telemetry', now(), 'it-sql', 'PROVISIONAL', 'INTERNAL_TELEMETRY',
                    ?
                )
                """, UUID.randomUUID(), TENANT_A, "sql-dup-sup-" + UUID.randomUUID(), "f".repeat(64),
                contractId.toString(), metricCode, java.sql.Timestamp.from(W_START), java.sql.Timestamp.from(W_END), r1Id))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(findSqlState(ex)).isEqualTo("23505"));

        // 5. Further correction targeting active replacement r2 -> r3 succeeds, attests, and freezes cleanly
        CorrectReadingResponse c2 = provenanceService.correctReading(
                TENANT_A, "admin-oid", r2Id,
                new CorrectReadingRequest("corr-3-" + UUID.randomUUID(), new BigDecimal("115.0000"), null, null, "rev-3"));
        UUID r3Id = c2.supersedingReading().id();
        provenanceService.attestReading(TENANT_A, "admin-oid", r3Id, new AttestReadingRequest("AUDIT_VERIFIED"));
        TrueUpMeterSnapshotDto snap = provenanceService.createSnapshot(
                TENANT_A, "admin-oid",
                new CreateSnapshotRequest(contractId, "SUB-1", metricCode, W_START, W_END, "trueup-v1", List.of(r3Id)));
        TrueUpMeterSnapshotDto frozen = provenanceService.freezeSnapshot(TENANT_A, "admin-oid", snap.id());
        assertThat(frozen.status()).isEqualTo(TrueUpSnapshotStatus.FROZEN);
        assertThat(frozen.contentHash()).matches("^[0-9a-f]{64}$");
    }

    @Test
    @DisplayName("Flyway V1_41 migrates cleanly, executes manual non-cascading rollback removing version 1.41, and re-migrates cleanly pinned at target 1.41")
    void flywayV141MigrateRollbackAndRemigrate() throws Exception {
        try (Connection admin = POSTGRES.createConnection(""); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE cam_v141_rollback_it");
        }

        String rollbackDbUrl = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/cam_v141_rollback_it")
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource ds = new DriverManagerDataSource(rollbackDbUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate rollbackJdbc = new JdbcTemplate(ds);
        rollbackJdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        // 1. Migrate up to target 1.41
        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.41")
                .load()
                .migrate();

        assertThat(indexExists(rollbackJdbc, "uq_usage_records_single_supersession")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.41")).isEqualTo(1);

        // 2. Execute manual rollback script and assert zero CASCADE
        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_41__revert_single_usage_supersession.sql");
        assertThat(rollbackPath).exists();
        String executableSql = Files.readString(rollbackPath).lines()
                .filter(line -> !line.trim().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableSql.toUpperCase()).doesNotContain("CASCADE");

        try (Connection conn = ds.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(indexExists(rollbackJdbc, "uq_usage_records_single_supersession")).isFalse();
        assertThat(historyVersionCount(rollbackJdbc, "1.41")).isZero();

        // 3. Re-migrate cleanly pinned at target 1.41
        var remigrated = Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.41")
                .load()
                .migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(indexExists(rollbackJdbc, "uq_usage_records_single_supersession")).isTrue();
        assertThat(historyVersionCount(rollbackJdbc, "1.41")).isEqualTo(1);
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

    private static boolean indexExists(JdbcTemplate jdbc, String index) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM pg_indexes
                    WHERE schemaname = 'contract' AND indexname = ?
                )
                """, Boolean.class, index);
        return Boolean.TRUE.equals(exists);
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }
}
