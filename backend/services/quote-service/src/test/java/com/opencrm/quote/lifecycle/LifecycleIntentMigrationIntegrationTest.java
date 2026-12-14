package com.opencrm.quote.lifecycle;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-548 PostgreSQL 16 integration proof for {@code V1_29__widen_lifecycle_change_intents.sql}
 * and its manual non-CASCADE rollback {@code db/rollback/V1_29__revert_lifecycle_change_intents.sql}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-548 V1_29 lifecycle_changes intent CHECK widening and rollback")
class LifecycleIntentMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    private static final List<String> CANONICAL_INTENTS = List.of(
            "RENEW", "AMEND", "CANCEL", "SUSPEND", "RESUME",
            "TRANSFER", "CONVERT", "TRUE_UP", "RESTRUCTURE");

    @Test
    void v129AcceptsAllNineCanonicalIntentsRejectsLegacyAndSupportsRollbackAndRemigrate() throws Exception {
        migrations("1.29").migrate();

        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            // All 9 canonical tokens accepted by chk_lifecycle_changes_intent
            for (String intent : CANONICAL_INTENTS) {
                assertThat(insertLifecycleChange(connection, intent)).isEqualTo(1);
            }
            // Non-canonical legacy & unknown tokens rejected with SQLSTATE 23514 (check_violation)
            for (String invalid : List.of("EXTEND", "EXPAND", "EXTENSION", "EXPANSION", "UNKNOWN")) {
                assertThatThrownBy(() -> insertLifecycleChange(connection, invalid))
                        .isInstanceOf(SQLException.class)
                        .extracting(err -> ((SQLException) err).getSQLState())
                        .isEqualTo("23514");
            }

            // Clean non-AMEND rows before running manual rollback
            try (Statement st = connection.createStatement()) {
                st.executeUpdate("DELETE FROM quote.lifecycle_changes WHERE intent <> 'AMEND'");
            }

            // Execute manual non-CASCADE rollback script
            String rollbackSql = Files.readString(rollbackScript());
            assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
            try (Statement st = connection.createStatement()) {
                st.execute(rollbackSql);
            }

            // Verify version 1.29 removed from flyway_schema_history and RENEW rejected again
            try (Statement st = connection.createStatement();
                 var rs = st.executeQuery("SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.29'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
            assertThat(insertLifecycleChange(connection, "AMEND")).isEqualTo(1);
            assertThatThrownBy(() -> insertLifecycleChange(connection, "RENEW"))
                    .isInstanceOf(SQLException.class)
                    .extracting(err -> ((SQLException) err).getSQLState())
                    .isEqualTo("23514");

            // Re-migrate cleanly and verify V1_29 restored
            migrations("1.29").migrate();
            try (Statement st = connection.createStatement();
                 var rs = st.executeQuery("SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.29' AND success = true")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
            assertThat(insertLifecycleChange(connection, "RENEW")).isEqualTo(1);
            assertThat(insertLifecycleChange(connection, "TRUE_UP")).isEqualTo(1);
        }
    }

    private static int insertLifecycleChange(Connection connection, String intent) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO quote.lifecycle_changes
                    (id, tid, intent, initiation_trigger, status, revision, version,
                     action_date, contract_effective_date, contract_id, currency_code, output_mode, created_by)
                VALUES (?, 'tenant-548', ?, 'MANUAL', 'DRAFT', 1, 0,
                        DATE '2026-12-01', DATE '2026-12-01', ?, 'USD', 'QUOTE', 'test-user')
                """)) {
            ps.setObject(1, UUID.randomUUID());
            ps.setString(2, intent);
            ps.setObject(3, UUID.randomUUID());
            return ps.executeUpdate();
        }
    }

    private static Flyway migrations(String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(MigrationVersion.fromVersion(target));
        }
        return config.load();
    }

    private static Path rollbackScript() {
        Path fromModule = Path.of("src/main/resources/db/rollback/V1_29__revert_lifecycle_change_intents.sql");
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        Path fromRoot = Path.of("backend/services/quote-service/src/main/resources/db/rollback/V1_29__revert_lifecycle_change_intents.sql");
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("V1_29 rollback script not found from " + Path.of("").toAbsolutePath());
    }
}
