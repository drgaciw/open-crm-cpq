package com.opencrm.pricing.contracted;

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
@DisplayName("DRG-1027/1030/1031 V23 Flyway migrate -> non-CASCADE rollback -> re-migrate IT (pinned target 23)")
class PricingContractedModesMigrationIntegrationTest {

    @Test
    void v23MigrateNonCascadeRollbackAndRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V23__pricing_contracted_modes_and_migration_credits.sql");
        String rollbackSql = readResource("db/rollback/V23__drop_pricing_contracted_modes_and_migration_credits.sql");

        assertThat(migrationSql).contains("SET search_path TO pricing;");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM pricing.flyway_schema_history WHERE version = '23';");

        try (PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_pricing_v23")
                .withUsername("test")
                .withPassword("test")) {
            db.start();

            Flyway first = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .schemas("pricing")
                    .locations("classpath:db/migration")
                    .target("23")
                    .load();
            first.migrate();
            first.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                assertThat(columnExists(conn, "contracted_prices", "application_mode")).isTrue();
                assertThat(columnExists(conn, "contracted_prices", "allowed_adjustments")).isTrue();
                assertThat(tableExists(conn, "migration_credit_consumptions")).isTrue();
                assertThat(flywayVersionRecorded(conn, "23")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                assertThat(columnExists(conn, "contracted_prices", "application_mode")).isFalse();
                assertThat(columnExists(conn, "contracted_prices", "allowed_adjustments")).isFalse();
                assertThat(tableExists(conn, "migration_credit_consumptions")).isFalse();
                assertThat(flywayVersionRecorded(conn, "23")).isFalse();
                assertThat(tableExists(conn, "contracted_prices")).isTrue();
            }

            Flyway remigrate = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .schemas("pricing")
                    .locations("classpath:db/migration")
                    .target("23")
                    .load();
            remigrate.migrate();
            remigrate.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                assertThat(columnExists(conn, "contracted_prices", "application_mode")).isTrue();
                assertThat(columnExists(conn, "contracted_prices", "allowed_adjustments")).isTrue();
                assertThat(tableExists(conn, "migration_credit_consumptions")).isTrue();
                assertThat(flywayVersionRecorded(conn, "23")).isTrue();
            }
        }
    }

    private static boolean tableExists(Connection conn, String tableName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'pricing' AND table_name = ?
                """)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static boolean columnExists(Connection conn, String tableName, String columnName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'pricing' AND table_name = ? AND column_name = ?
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
                "SELECT count(*) FROM pricing.flyway_schema_history WHERE version = ?")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = PricingContractedModesMigrationIntegrationTest.class
                .getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
