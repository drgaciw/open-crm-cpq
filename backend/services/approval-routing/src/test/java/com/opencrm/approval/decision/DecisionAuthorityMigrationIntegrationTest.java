package com.opencrm.approval.decision;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Tag("docker")
@DisplayName("DRG-310 / DRG-442..445 V1_20 Flyway migrate -> zero-CASCADE rollback -> re-migrate IT (pinned target 1.20)")
class DecisionAuthorityMigrationIntegrationTest {

    private static final List<String> V1_20_COLUMNS = List.of(
            "advisory_evaluation_id",
            "pricing_calculation_id",
            "policy_verdict_id",
            "authorized_action_id",
            "advisory_tier",
            "advisory_vocabulary",
            "minimum_policy_tier",
            "actual_route_tiers",
            "human_disposition",
            "capability_profile_version",
            "requested_model_id",
            "returned_model_id",
            "approved_release_id",
            "observed_release_id",
            "release_quarantined",
            "canonical_evidence_digest"
    );

    @Test
    void v120MigrateNonCascadeRollbackAndRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V1_20__decision_authority_and_advisory_separation.sql");
        String rollbackSql = readResource("db/rollback/V1_20__drop_decision_authority_and_advisory_separation.sql");

        assertThat(migrationSql)
                .contains("advisory_evaluation_id")
                .contains("authorized_action_id")
                .contains("release_quarantined")
                .contains("idx_decision_records_tenant_quote_version");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.20';");

        try (PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_approval_v120")
                .withUsername("test")
                .withPassword("test")) {
            db.start();

            Flyway first = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.20")
                    .load();
            first.migrate();
            first.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                for (String col : V1_20_COLUMNS) {
                    assertThat(columnExists(conn, "decision_records", col)).as(col).isTrue();
                }
                assertThat(indexExists(conn, "idx_decision_records_tenant_quote_version")).isTrue();
                assertThat(flywayVersionRecorded(conn, "1.20")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                for (String col : V1_20_COLUMNS) {
                    assertThat(columnExists(conn, "decision_records", col)).as("dropped " + col).isFalse();
                }
                assertThat(indexExists(conn, "idx_decision_records_tenant_quote_version")).isFalse();
                assertThat(flywayVersionRecorded(conn, "1.20")).isFalse();
            }

            Flyway remigrate = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.20")
                    .load();
            remigrate.migrate();
            remigrate.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                for (String col : V1_20_COLUMNS) {
                    assertThat(columnExists(conn, "decision_records", col)).as("remigrated " + col).isTrue();
                }
                assertThat(indexExists(conn, "idx_decision_records_tenant_quote_version")).isTrue();
                assertThat(flywayVersionRecorded(conn, "1.20")).isTrue();
            }
        }
    }

    private static boolean columnExists(Connection conn, String tableName, String columnName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_name = ? AND column_name = ?
                """)) {
            ps.setString(1, tableName);
            ps.setString(2, columnName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean indexExists(Connection conn, String indexName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM pg_indexes
                WHERE indexname = ?
                """)) {
            ps.setString(1, indexName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean flywayVersionRecorded(Connection conn, String version) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM flyway_schema_history WHERE version = ?")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = DecisionAuthorityMigrationIntegrationTest.class
                .getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
