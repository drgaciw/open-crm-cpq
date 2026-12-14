package com.opencrm.approval.inbox;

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
@DisplayName("DRG-1074 V1_21 Flyway migrate -> zero-CASCADE rollback -> re-migrate IT (pinned target 1.21)")
class DecisionInboxMigrationIntegrationTest {

    private static final List<String> V1_21_TABLES = List.of(
            "decision_inbox_cards",
            "decision_inbox_dispositions",
            "decision_dismissal_quality_telemetry"
    );

    @Test
    void v121MigrateNonCascadeRollbackAndRemigrateOnPostgres16() throws Exception {
        String migrationSql = readResource("db/migration/V1_21__decision_inbox_cards_and_dispositions.sql");
        String rollbackSql = readResource("db/rollback/V1_21__drop_decision_inbox_cards_and_dispositions.sql");

        assertThat(migrationSql)
                .contains("decision_inbox_cards")
                .contains("decision_inbox_dispositions")
                .contains("decision_dismissal_quality_telemetry")
                .contains("uq_decision_inbox_dispositions_card_idem")
                .contains("uq_decision_inbox_dispositions_card_rev_once");
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.21';");

        try (PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("opencrm_approval_v121")
                .withUsername("test")
                .withPassword("test")) {
            db.start();

            Flyway first = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.21")
                    .load();
            first.migrate();
            first.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                for (String table : V1_21_TABLES) {
                    assertThat(tableExists(conn, table)).as(table).isTrue();
                }
                assertThat(flywayVersionRecorded(conn, "1.21")).isTrue();

                try (Statement stmt = conn.createStatement()) {
                    stmt.execute(rollbackSql);
                }

                for (String table : V1_21_TABLES) {
                    assertThat(tableExists(conn, table)).as("dropped " + table).isFalse();
                }
                assertThat(flywayVersionRecorded(conn, "1.21")).isFalse();
            }

            Flyway remigrate = Flyway.configure()
                    .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
                    .locations("classpath:db/migration")
                    .target("1.21")
                    .load();
            remigrate.migrate();
            remigrate.validate();

            try (Connection conn = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
                for (String table : V1_21_TABLES) {
                    assertThat(tableExists(conn, table)).as("remigrated " + table).isTrue();
                }
                assertThat(flywayVersionRecorded(conn, "1.21")).isTrue();
            }
        }
    }

    private static boolean tableExists(Connection conn, String tableName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name = ?
                """)) {
            ps.setString(1, tableName);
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
        try (InputStream in = DecisionInboxMigrationIntegrationTest.class
                .getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
