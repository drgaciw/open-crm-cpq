package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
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
import java.util.concurrent.Executors;

import static com.opencrm.contract.commitment.MinimumSpendServiceTest.*;
import static com.opencrm.contract.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
class CommitmentLedgerIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");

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

    @Test
    void concurrentClosePersistsOneEventAndRejectsReissuedCreditAcrossPeriods() throws Exception {
        String url = DB.getJdbcUrl() + (DB.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        var ds = new DriverManagerDataSource(url, DB.getUsername(), DB.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");
        var flyway = Flyway.configure().dataSource(ds).schemas("contract").defaultSchema("contract")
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

        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var ledger = new JdbcCommitmentLedger(jdbc);
        seed(jdbc, TENANT, RECORDED);
        var newerTerms = new MinimumSpend.Agreement("A", 5, START, END, "USD", TERMS.rounding(),
                TERMS.minimum(), TERMS.billing(), TERMS.carry(), TERMS.eligibleSkus(), List.of());
        var newer = new RecordedAgreement(newerTerms, List.of(), RECORDED.billedEvidence());
        seed(jdbc, UUID.randomUUID(), newer);
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute(revertAgreements))
                    .isInstanceOf(SQLException.class).hasMessageContaining("Refusing rollback");
        }
        assertThat(ledger.recorded(TENANT, "A", 4, START)).contains(RECORDED);
        assertThat(ledger.recorded(UUID.randomUUID(), "A", 4, START)).isEmpty();
        assertThat(ledger.recorded(TENANT, "A", 5, START)).isEmpty();
        assertThat(ledger.recorded(TENANT, "A", 4, START.plusDays(1))).isEmpty();
        var service = new MinimumSpendService(ledger, new CommitmentProperties(true));
        var request = input("invoice-1", 1, null);
        Callable<Settlement> close = () -> tx.execute(status -> service.close(TENANT, "actor", request));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = pool.invokeAll(List.of(close, close));
            var original = attempts.getFirst().get();
            assertThat(attempts.getLast().get()).isEqualTo(original);
            assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(original);
            seed(jdbc, TENANT, correctedStatement());
            var correction = new ClosePeriod("A", 4, START, null, null, null);
            var revised = tx.execute(status -> service.close(TENANT, "actor", correction));
            assertThat(revised.input().supersedes()).isEqualTo(original.id());
            assertThat(revised.input().billedEvidenceRef()).isEqualTo("invoice-2");
        }
        var next = new MinimumSpend.Agreement("A", 5, START.plusYears(1), END.plusYears(1), "USD",
                TERMS.rounding(), TERMS.minimum(), TERMS.billing(), TERMS.carry(), TERMS.eligibleSkus(), List.of());
        seed(jdbc, TENANT, new RecordedAgreement(next, RECORDED.newCredits(), Map.of("empty", List.of())));
        var reuse = new ClosePeriod(next.id(), next.version(), next.start(), 1, null, "empty");
        assertThatThrownBy(() -> tx.execute(status -> service.close(TENANT, "actor", reuse)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("MINIMUM_SPEND_CONFLICT"));
        seed(jdbc, TENANT, newer);
        assertThat(ledger.recorded(TENANT, "A", 4, START)).contains(newer);
        assertThat(ledger.recorded(TENANT, "A", 3, START)).isEmpty();
        assertThatThrownBy(() -> tx.execute(status -> service.close(TENANT, "actor",
                new ClosePeriod("A", 4, START, null, null, null))))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commitment_settlements", Integer.class)).isEqualTo(2);
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute(rollback))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("Refusing rollback");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commitment_settlements", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject(history, Integer.class)).isOne();
        flyway.validate();
    }
}
