package com.opencrm.quote.evidence;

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
 * DRG-312 (A3.1..A3.3) PostgreSQL 16 Flyway V1_32 migration, single-transaction non-CASCADE rollback,
 * and re-migrate integration test pinned strictly to {@code .target("1.32")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-312 PostgreSQL 16 V1_32 quote_advisory_evidence migration + .target('1.32') rollback IT")
class QuoteRevisionEvidenceMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @Test
    @DisplayName("V1_32 migrate -> verify quote_advisory_evidence table & columns -> non-CASCADE rollback -> re-migrate pinned to .target('1.32')")
    void v132MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/V1_32__drop_quote_revision_advisory_evidence.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.32';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.32")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        Integer tableCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'quote' AND table_name = 'quote_advisory_evidence'",
                Integer.class);
        assertThat(tableCount).isEqualTo(1);

        List<String> expectedColumns = List.of(
                "id", "tenant_id", "quote_id", "quote_version", "trace_id", "advisory_evaluation_id",
                "pricing_calculation_id", "policy_verdict_id", "authorized_action_id",
                "rubric_version", "rubric_digest", "feature_hash", "evaluator_version",
                "calibration_version", "capability_profile_version", "requested_model_id",
                "returned_model_id", "approved_release_id", "observed_release_id",
                "canonical_evidence_digest", "status", "payload_json", "recorded_at");
        for (String col : expectedColumns) {
            assertThat(columnExists(jdbc, col)).as(col).isTrue();
        }

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        Integer afterRollbackTable = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'quote' AND table_name = 'quote_advisory_evidence'",
                Integer.class);
        assertThat(afterRollbackTable).isZero();
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.32'", Integer.class);
        assertThat(afterRollbackHistory).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.32")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.32' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
    }

    private static boolean columnExists(JdbcTemplate jdbc, String columnName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'quote' AND table_name = 'quote_advisory_evidence' AND column_name = ?
                """, Integer.class, columnName);
        return count != null && count == 1;
    }
}
