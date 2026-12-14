package com.opencrm.ai.ledger;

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
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-511 / DRG-523 / A3.4 PostgreSQL 16 Flyway V7 migration, single-transaction non-CASCADE rollback,
 * and re-migrate integration test pinned strictly to {@code .target("7")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-511/523/A3.4 PostgreSQL 16 V7 agent spend reservations & release quarantine migration + .target('7') rollback IT")
class AgentSpendAndQuarantineMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @Test
    @DisplayName("V7 migrate -> verify table & 6 quarantine columns -> non-CASCADE rollback -> re-migrate pinned to .target('7')")
    void v7MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/V7__drop_agent_spend_reservations_and_release_quarantine.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM ai.flyway_schema_history WHERE version = '7';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("7")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'ai' AND table_name = 'agent_spend_reservations'",
                Integer.class);
        assertThat(tableCount).isEqualTo(1);

        List<String> quarantineCols = List.of(
                "requested_model_id", "returned_model_id", "approved_release_id",
                "observed_release_id", "release_quarantined", "quarantine_reason");
        for (String col : quarantineCols) {
            assertThat(columnExists(jdbc, "decision_evaluation_runs", col)).as(col).isTrue();
        }

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        Integer afterRollbackTable = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'ai' AND table_name = 'agent_spend_reservations'",
                Integer.class);
        assertThat(afterRollbackTable).isZero();
        for (String col : quarantineCols) {
            assertThat(columnExists(jdbc, "decision_evaluation_runs", col)).as(col).isFalse();
        }
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '7'", Integer.class);
        assertThat(afterRollbackHistory).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("ai")
                .defaultSchema("ai")
                .locations("classpath:db/migration")
                .target("7")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai.flyway_schema_history WHERE version = '7' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
        assertThat(columnExists(jdbc, "decision_evaluation_runs", "release_quarantined")).isTrue();
    }

    private static boolean columnExists(JdbcTemplate jdbc, String tableName, String columnName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'ai' AND table_name = ? AND column_name = ?
                """, Integer.class, tableName, columnName);
        return count != null && count == 1;
    }
}
