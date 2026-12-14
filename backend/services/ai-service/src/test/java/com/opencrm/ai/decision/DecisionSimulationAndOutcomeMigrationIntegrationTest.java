package com.opencrm.ai.decision;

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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-1072 / DRG-1073 PostgreSQL 16 Flyway V8 migration, append-only 42501 trigger verification,
 * single-transaction non-CASCADE rollback, and re-migrate integration test pinned strictly to {@code .target("8")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-1072/1073 PostgreSQL 16 V8 simulation & outcome validation migration + .target('8') rollback IT")
class DecisionSimulationAndOutcomeMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    @Test
    @DisplayName("V8 migrate -> verify tables & append-only 42501 triggers -> rollback -> re-migrate pinned to .target('8')")
    void v8MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/R8__decision_rubric_simulation_and_outcome_validation.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM ai.flyway_schema_history WHERE version = '8';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("8")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        List<String> tables = List.of(
                "decision_rubric_simulations",
                "decision_outcome_observations",
                "decision_profile_guardrail_events");
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table).isTrue();
        }

        UUID simId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai.decision_rubric_simulations (
                    id, tenant_id, rubric_key, execution_mode, actor_id, promotion_blocked,
                    total_cases, compared_cases, changed_recommendations, rank_reversals,
                    authority_violations, summary_json
                ) VALUES (?, 'tenant-a', 'deal-priority', 'OFFLINE_RECORDED_REPLAY', 'alice', false,
                          2, 2, 1, 1, 0, '{}'::jsonb)
                """, simId);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE ai.decision_rubric_simulations SET promotion_blocked = true WHERE id = ?", simId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM ai.decision_rubric_simulations WHERE id = ?", simId))
                .isInstanceOf(DataAccessException.class);

        UUID eventId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO ai.decision_profile_guardrail_events (
                    id, tenant_id, profile_key, candidate_version, prior_policy_reference, action,
                    breached_segment, segment_sample_size, responsible_reviewer, reason_code, evidence_json
                ) VALUES (?, 'tenant-a', 'deal-priority', 'v2', 'policy-v1', 'REVERTED',
                          'ENTERPRISE', 40, 'reviewer-1', 'CRITICAL_SEGMENT_GUARDRAIL_BREACHED', '{}'::jsonb)
                """, eventId);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE ai.decision_profile_guardrail_events SET action = 'PROMOTED' WHERE id = ?", eventId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM ai.decision_profile_guardrail_events WHERE id = ?", eventId))
                .isInstanceOf(DataAccessException.class);

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " dropped").isFalse();
        }
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '8'", Integer.class);
        assertThat(afterRollbackHistory).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("8")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '8' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " recreated").isTrue();
        }
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'ai' AND table_name = ?
                """, Integer.class, tableName);
        return count != null && count == 1;
    }
}
