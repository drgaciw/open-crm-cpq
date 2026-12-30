package com.opencrm.contract.commitment;

import com.opencrm.audit.AuditTrailService;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.ContractAssetManagementApplication;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.servlet.Filter;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import static com.opencrm.contract.commitment.MinimumSpendServiceTest.*;
import static com.opencrm.contract.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
class CommitmentLedgerIntegrationTest {
    @Container
    static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");

    private static void seed(JdbcTemplate jdbc, UUID tenant, RecordedAgreement recorded) {
        var terms = recorded.agreement();
        jdbc.update("""
                INSERT INTO commitment_agreements (tenant_id, agreement_id, agreement_version, period_start, snapshot)
                VALUES (?, ?, ?, ?, CAST(? AS json))
                ON CONFLICT (tenant_id, agreement_id, agreement_version, period_start)
                DO UPDATE SET snapshot = EXCLUDED.snapshot
                """, tenant, terms.id(), terms.version(), terms.start(),
                JsonMapper.builder().build().writeValueAsString(recorded));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> url("contract"));
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    private static String url(String schema) {
        return DB.getJdbcUrl() + (DB.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    @Test
    void originalRollbackCycleRemainsIsolatedAt14431() throws Exception {
        var ds = new DriverManagerDataSource(url("legacy"), DB.getUsername(), DB.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS legacy");
        var flyway = Flyway.configure().dataSource(ds).schemas("legacy").defaultSchema("legacy")
                .target("1.44.3.1").load();
        flyway.migrate();
        String revertAgreements = Files.readString(Path.of(
                "src/main/resources/db/rollback/V1_44_3_1__revert_recorded_commitment_agreements.sql"));
        String rollback = Files.readString(Path.of("src/main/resources/db/rollback/V1_44_3__revert_minimum_spend.sql"));
        // Send the DO blocks intact. Revert the empty tables in reverse migration order.
        jdbc.execute(revertAgreements);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version = '1.44.3.1'",
                Integer.class)).isZero();
        jdbc.execute(rollback);
        String history = "SELECT count(*) FROM flyway_schema_history WHERE version = '1.44.3' AND success";
        assertThat(jdbc.queryForObject(history, Integer.class)).isZero();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);

        seed(jdbc, TENANT, RECORDED);
        insertLegacySettlement(jdbc, TENANT, RECORDED);
        for (String script : List.of(revertAgreements, rollback)) {
            try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
                assertThatThrownBy(() -> statement.execute(script))
                        .isInstanceOf(SQLException.class).hasMessageContaining("Refusing rollback");
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commitment_settlements", Integer.class)).isOne();
        assertThat(jdbc.queryForObject(history, Integer.class)).isOne();
        flyway.validate();
    }

    private static Settlement insertLegacySettlement(JdbcTemplate jdbc, UUID tenant, RecordedAgreement snapshot) {
        var input = new Settlement.Input(TERMS, 1, null, snapshot.billedEvidence().get("invoice-1"),
                snapshot.newCredits(), "invoice-1");
        var result = MinimumSpend.calculate(TERMS, input.charges(), input.newCredits());
        var id = UUID.randomUUID();
        var event = new Settlement.SettlementReadyV1(id, tenant, "A", 4, START, END, 1, null, "USD",
                result.due(), result.payment(), result.priceReduction());
        var row = new Settlement(id, tenant, "original", input, result, event);
        jdbc.update("""
                INSERT INTO commitment_settlements (tenant_id, agreement_id, period_start, revision, settlement_id, evidence)
                VALUES (?, 'A', ?, 1, ?, CAST(? AS json))
                """, tenant, START, id, JsonMapper.builder().build().writeValueAsString(row));
        return row;
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired CommitmentLedger ledger;
    @Autowired CommitmentCloseAuditor auditor;
    @Autowired AuditTrailService trail;
    @Autowired MinimumSpendService disabled;
    @Autowired WebApplicationContext context;

    @Test
    void concurrentClosePersistsOneEventAndRejectsReissuedCreditAcrossPeriods() throws Exception {
        var service = new MinimumSpendService(ledger, new CommitmentProperties(true), auditor);
        var other = UUID.randomUUID();
        upgradeExistingEvidenceAndReplay(service, other);

        seed(jdbc, TENANT, RECORDED);
        assertThat(jdbc.queryForObject("SELECT snapshot_version FROM commitment_agreements WHERE tenant_id = ?",
                String.class, TENANT)).isEqualTo("v1");
        var newerTerms = new MinimumSpend.Agreement("A", 5, START, END, "USD", TERMS.rounding(),
                TERMS.minimum(), TERMS.billing(), TERMS.carry(), TERMS.eligibleSkus(), List.of());
        var newer = new RecordedAgreement(newerTerms, List.of(), RECORDED.billedEvidence());
        seed(jdbc, other, newer);
        assertThat(ledger.recorded(TENANT, "A", 4, START)).contains(RECORDED);
        assertThat(ledger.recorded(UUID.randomUUID(), "A", 4, START)).isEmpty();
        assertThat(ledger.recorded(TENANT, "A", 5, START)).isEmpty();
        assertThat(ledger.recorded(TENANT, "A", 4, START.plusDays(1))).isEmpty();
        var request = input("invoice-1", 1, null);
        var barrier = new CyclicBarrier(2);
        Callable<Settlement> first = () -> { barrier.await(); return service.close(TENANT, "first", request); };
        Callable<Settlement> second = () -> { barrier.await(); return service.close(TENANT, "second", request); };
        Settlement original;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = pool.invokeAll(List.of(first, second));
            original = attempts.getFirst().get();
            assertThat(attempts.getLast().get()).isEqualTo(original);
        }
        assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(original);
        assertThat(jdbc.queryForList("SELECT principal FROM audit_entries WHERE tenant_id = ? ORDER BY id",
                String.class, TENANT.toString())).containsExactly(original.actor(),
                        original.actor().equals("first") ? "second" : "first");
        assertThat(jdbc.queryForList("SELECT action FROM audit_entries WHERE tenant_id = ? ORDER BY id",
                String.class, TENANT.toString())).containsExactly("COMMITMENT_CLOSE_ACCEPTED", "COMMITMENT_CLOSE_REPLAYED");

        seed(jdbc, TENANT, correctedStatement());
        var correction = new ClosePeriod("A", 4, START, null, null, null);
        var revised = service.close(TENANT, "corrector", correction);
        assertThat(revised.input().supersedes()).isEqualTo(original.id());
        assertThat(revised.input().billedEvidenceRef()).isEqualTo("invoice-2");
        assertThat(revised.event().debitDelta()).isEqualByComparingTo("-1300");
        assertThat(revised.event().paymentDelta()).isEqualByComparingTo("300");
        assertThat(service.close(TENANT, "retry", correction)).isEqualTo(revised);
        assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(original);

        var next = new MinimumSpend.Agreement("A", 5, START.plusYears(1), END.plusYears(1), "USD",
                TERMS.rounding(), TERMS.minimum(), TERMS.billing(), TERMS.carry(), TERMS.eligibleSkus(), List.of());
        seed(jdbc, TENANT, new RecordedAgreement(next, RECORDED.newCredits(), Map.of("empty", List.of())));
        var reuse = new ClosePeriod(next.id(), next.version(), next.start(), 1, null, "empty");
        assertThatThrownBy(() -> service.close(TENANT, "reuse", reuse))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("MINIMUM_SPEND_CONFLICT"));
        assertThat(ledger.latestForPeriod(TENANT, "A", next.start())).isEmpty();
        seed(jdbc, TENANT, newer);
        assertThat(ledger.recorded(TENANT, "A", 4, START)).contains(newer);
        assertThat(ledger.recorded(TENANT, "A", 3, START)).isEmpty();
        assertThatThrownBy(() -> service.close(TENANT, "stale", correction))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(jdbc.queryForList("""
                SELECT evidence #>> '{event,eventId}' FROM commitment_settlements
                WHERE tenant_id = ? AND evidence_version = 'v1' ORDER BY revision
                """, String.class, TENANT)).containsExactly(original.id().toString(), revised.id().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commitment_source_claims WHERE tenant_id = ?",
                Integer.class, TENANT)).isEqualTo(2);

        assertThatThrownBy(() -> disabled.close(TENANT, "disabled", request)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.close(TENANT, "invalid", null)).isInstanceOf(BusinessException.class);
        var missing = UUID.randomUUID();
        assertThatThrownBy(() -> service.close(missing, "missing", request)).isInstanceOf(BusinessException.class);
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        mvc.perform(post(CommitmentController.PATH + "/close")
                .header("Authorization", TestTokens.user("admin", "Admin").tenant(TENANT.toString()).bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{")).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForList("""
                SELECT principal || ':' || (details::json ->> 'status') FROM audit_entries
                WHERE action = 'COMMITMENT_CLOSE_REJECTED' AND tenant_id = ? ORDER BY id
                """, String.class, TENANT.toString())).containsExactly(
                        "reuse:409", "stale:409", "disabled:404", "invalid:400", TestTokens.oidOf("admin") + ":400");
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM audit_entries WHERE principal = 'missing'", String.class))
                .isEqualTo(missing.toString());
        assertThat(jdbc.queryForObject("SELECT action FROM audit_entries WHERE principal = 'corrector'", String.class))
                .isEqualTo("COMMITMENT_CLOSE_CORRECTED");
        var chain = trail.verifyChainIntegrity();
        assertThat(chain.intact()).as("audit chain: %s", chain.reason()).isTrue();
        assertThat(chain.entriesChecked()).isEqualTo(11);
    }

    private void upgradeExistingEvidenceAndReplay(MinimumSpendService service, UUID tenant) throws Exception {
        var ds = new DriverManagerDataSource(url("contract"), DB.getUsername(), DB.getPassword());
        // Hibernate validate needs the latest schema at context start. Roll V1_48 and V1_47
        // back so this cycle still begins at 1.46, then restore latest after the 1.47 replay.
        var schema = new JdbcTemplate(ds);
        schema.execute(Files.readString(Path.of(
                "src/main/resources/db/rollback/R1_48__unpin_attested_frozen_trueup_snapshots.sql")));
        schema.execute(Files.readString(Path.of(
                "src/main/resources/db/rollback/R1_47__drop_commitment_evidence_versions.sql")));
        var flyway = Flyway.configure().dataSource(ds).schemas("contract").defaultSchema("contract")
                .target("1.47").load();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.46");
        var snapshot = new RecordedAgreement(TERMS, RECORDED.newCredits(), Map.of("invoice-1", List.of(usage("8700.00"))));
        seed(jdbc, tenant, snapshot);
        var row = insertLegacySettlement(jdbc, tenant, snapshot);
        String snapshots = "SELECT snapshot::text FROM commitment_agreements";
        String evidence = "SELECT evidence::text FROM commitment_settlements";
        var before = jdbc.queryForObject(snapshots, String.class);
        var original = jdbc.queryForObject(evidence, String.class);
        assertThat(before).contains("8700.00");
        assertThat(original).contains("8700.00");
        assertThat(flyway.migrate().migrationsExecuted).isOne();
        String rollback = Files.readString(Path.of(
                "src/main/resources/db/rollback/R1_47__drop_commitment_evidence_versions.sql"));
        checkVersion(ds, "commitment_agreements", "snapshot_version", rollback);
        checkVersion(ds, "commitment_settlements", "evidence_version", rollback);
        new JdbcTemplate(ds).execute(rollback);
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.46");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM information_schema.columns WHERE table_schema = 'contract'
                AND table_name IN ('commitment_agreements','commitment_settlements')
                AND column_name IN ('snapshot_version','evidence_version')
                """, Integer.class)).isZero();
        assertThat(jdbc.queryForObject(snapshots, String.class)).isEqualTo(before);
        assertThat(jdbc.queryForObject(evidence, String.class)).isEqualTo(original);
        assertThat(flyway.migrate().migrationsExecuted).isOne();
        flyway.validate();
        assertThat(jdbc.queryForObject(snapshots, String.class)).isEqualTo(before);
        assertThat(ledger.recorded(tenant, "A", 4, START)).contains(snapshot);
        assertThat(service.close(tenant, "legacy-retry", input("invoice-1", 1, null))).isEqualTo(row);
        assertThat(jdbc.queryForObject(evidence, String.class)).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT tenant_id FROM audit_entries WHERE principal = 'legacy-retry'",
                String.class)).isEqualTo(tenant.toString());
        Flyway.configure().dataSource(ds).schemas("contract").defaultSchema("contract").load().migrate();
    }

    private void checkVersion(DriverManagerDataSource ds, String table, String column, String rollback) throws Exception {
        assertThat(jdbc.queryForObject("SELECT " + column + " FROM " + table, String.class)).isEqualTo("v1");
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            String update = "UPDATE " + table + " SET " + column + " = ";
            assertThatThrownBy(() -> statement.execute(update + "'v2'"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23514"));
            assertThatThrownBy(() -> statement.execute(update + "NULL"))
                    .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("23502"));
            // Simulate a future version, then undo the entire experiment on the same connection.
            connection.setAutoCommit(false);
            statement.execute("ALTER TABLE " + table + " DROP CONSTRAINT ck_" + table + "_" + column);
            statement.execute(update + "'v2'");
            assertThatThrownBy(() -> statement.execute(rollback))
                    .isInstanceOf(SQLException.class).hasMessageContaining("Refusing rollback");
            connection.rollback();
        }
    }
}
