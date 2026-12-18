package com.opencrm.quote.evidence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-612 (Decision A3.1..A3.4) PostgreSQL 16 Flyway V1_35 migration, append-only 42501 trigger verification,
 * single-transaction non-CASCADE rollback ({@code db/rollback/R1_35...}), and re-migrate IT pinned strictly
 * to {@code .target("1.35")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-612 PostgreSQL 16 V1_35 commercial_decision_pricing_audits migration + .target('1.35') rollback IT")
class CommercialDecisionAuditMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    @Test
    @DisplayName("V1_35 migrate -> verify table, dedupe constraint & append-only 42501 triggers -> non-CASCADE rollback -> re-migrate pinned to .target('1.35')")
    void v135MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/R1_35__commercial_decision_audit_pricing_rule_outcomes.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.35';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.35")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        assertThat(tableExists(jdbc, "commercial_decision_pricing_audits")).isTrue();

        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO quote.commercial_decision_pricing_audits (
                    id, tenant_id, authorized_scope, subject_type, subject_id, business_revision,
                    intent, effective_time, correlation_trace_id, feature_hash, rubric_version,
                    rubric_digest, evaluator_id, calibration_version, evaluation_id,
                    pricing_calculation_id, policy_id, policy_version, pricing_mode,
                    waterfall_trace_digest, inputs_snapshot_digest, governance_verdict_id,
                    authorization_id, applied_line_id, capability_profile_version, transport,
                    account_tier, requested_model_id, returned_model_id, approved_release_id,
                    observed_release_id, release_identity_observed, canonical_evidence_digest,
                    status, requalification_required, recorded_by
                ) VALUES (
                    ?, 'tenant-a', 'scope-emea', 'QUOTE', 'Q-100', 8,
                    'RENEW', '2026-12-10T00:00:00Z', 'trace-1', repeat('a', 64), 'rubric-v2',
                    repeat('b', 64), 'jev-eval', 'cal-v1', 'eval-8',
                    'calc-1', 'pol-1', 'v3', 'EXCESS_ONLY',
                    repeat('c', 64), repeat('d', 64), 'verdict-1',
                    'auth-1', 'line-1', 'cap-v2', 'REST_TLS',
                    'ENTERPRISE', 'typesafe/jev', 'typesafe/jev', 'jev-1.13',
                    'jev-1.13', true, repeat('e', 64),
                    'ACTIVE', false, 'admin-1'
                )
                """, id);

        // Append-only 42501 enforcement
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE quote.commercial_decision_pricing_audits SET status = 'SUPERSEDED' WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM quote.commercial_decision_pricing_audits WHERE id = ?", id))
                .isInstanceOf(DataAccessException.class);

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        assertThat(tableExists(jdbc, "commercial_decision_pricing_audits")).isFalse();
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.35'", Integer.class);
        assertThat(afterRollbackHistory).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.35")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.35' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
        assertThat(tableExists(jdbc, "commercial_decision_pricing_audits")).isTrue();
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'quote' AND table_name = ?
                """, Integer.class, tableName);
        return count != null && count == 1;
    }
}
