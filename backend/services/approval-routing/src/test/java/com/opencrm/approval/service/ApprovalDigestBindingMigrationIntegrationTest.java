package com.opencrm.approval.service;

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

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Tag("docker")
@DisplayName("DRG-1025 V1_19 Flyway migrate -> non-CASCADE rollback -> re-migrate IT (pinned target 1.19)")
class ApprovalDigestBindingMigrationIntegrationTest {

    @Test
    void v119MigrateNonCascadeRollbackAndRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V1_19__approval_digest_binding.sql");
        String rollbackSql = readResource("db/rollback/V1_19__drop_approval_digest_binding.sql");

        assertThat(migrationSql).contains("policy_version").contains("calculation_digest");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.19';");

        try (PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_approval_v119")
                .withUsername("test")
                .withPassword("test")) {
            db.start();

            Flyway first = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.19")
                    .load();
            first.migrate();
            first.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                assertThat(columnExists(conn, "approval_requests", "policy_version")).isTrue();
                assertThat(columnExists(conn, "approval_requests", "lifecycle_revision")).isTrue();
                assertThat(columnExists(conn, "approval_requests", "calculation_digest")).isTrue();
                assertThat(columnExists(conn, "approval_requests", "evaluated_periods_json")).isTrue();
                assertThat(flywayVersionRecorded(conn, "1.19")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(columnExists(conn, "approval_requests", "policy_version")).isFalse();
                assertThat(columnExists(conn, "approval_requests", "lifecycle_revision")).isFalse();
                assertThat(columnExists(conn, "approval_requests", "calculation_digest")).isFalse();
                assertThat(columnExists(conn, "approval_requests", "evaluated_periods_json")).isFalse();
                assertThat(flywayVersionRecorded(conn, "1.19")).isFalse();
            }

            Flyway remigrate = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.19")
                    .load();
            remigrate.migrate();
            remigrate.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                assertThat(columnExists(conn, "approval_requests", "policy_version")).isTrue();
                assertThat(columnExists(conn, "approval_requests", "calculation_digest")).isTrue();
                assertThat(flywayVersionRecorded(conn, "1.19")).isTrue();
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
        try (InputStream in = ApprovalDigestBindingMigrationIntegrationTest.class
                .getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
