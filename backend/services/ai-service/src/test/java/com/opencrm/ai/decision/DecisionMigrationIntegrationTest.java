package com.opencrm.ai.decision;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-1069 / DRG-1070 / DRG-1071 PostgreSQL 16 Flyway V6 migration, append-only 42501 trigger,
 * and single-transaction non-CASCADE rollback + re-migrate IT pinned to {@code .target("6")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-1069..1071 PostgreSQL 16 V6 decision rubrics & evaluation runs migration + .target('6') rollback IT")
class DecisionMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @Test
    @DisplayName("V6 migrate -> 42501 append-only evaluation run trigger -> non-CASCADE rollback -> re-migrate pinned to .target('6')")
    void v6MigrateAppendOnlyAndCleanRollback() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("6")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        UUID rubricId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai.decision_rubric_versions (
                    id, tenant_id, rubric_key, version_number, status, author_id, package_digest_sha256,
                    definition_json, capability_profile_json
                ) VALUES (?, 'tenant-it', 'deal-priority', 1, 'ACTIVE', 'author-1', ?, '{}'::jsonb, '{}'::jsonb)
                """, rubricId, "a".repeat(64));
        jdbc.update("""
                INSERT INTO ai.decision_evaluation_runs (
                    id, tenant_id, rubric_version_id, provider, requested_model, criteria_order_json,
                    confidence_semantics, status
                ) VALUES (?, 'tenant-it', ?, 'JEV', 'typesafe/jev-1.13', '[]'::jsonb, 'DERIVED', 'EVALUATED')
                """, runId, rubricId);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE ai.decision_evaluation_runs SET status = 'INVALID' WHERE id = ?", runId))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM ai.decision_evaluation_runs WHERE id = ?", runId))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        String rollbackSql = new ClassPathResource("db/rollback/V6__drop_decision_rubrics_and_packages.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        Integer afterRollback = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '6'", Integer.class);
        assertThat(afterRollback).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("6")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '6' AND success = true", Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
    }

    private static Throwable rootCause(Throwable t) {
        Throwable curr = t;
        while (curr.getCause() != null) {
            curr = curr.getCause();
        }
        return curr;
    }
}
