package com.opencrm.crm.event;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-462 Slice 3 PostgreSQL 16 Flyway V27 migrate -> rollback -> re-migrate integration test.
 */
@Tag("docker")
@Tag("integration")
@Testcontainers
@DisplayName("crm Flyway V27 deal renewal source-contract migrate/rollback/re-migrate")
class RenewalOpportunityMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @Test
    void v27MigratesRollsBackCleanlyAndRemigrates() throws Exception {
        Flyway flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("crm")
                .locations("classpath:db/migration")
                .placeholders(Map.of("crm_base_currency", "USD"))
                .target("27")
                .load();

        flyway.migrate();
        flyway.validate();

        try (Connection conn = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            assertThat(v27Columns(conn)).containsExactlyInAnyOrder(
                    "source_contract_id", "source_term_end", "renewal_opportunity_id", "renewal_dedupe_key");
            assertThat(indexExists(conn, "uq_deals_renewal_dedupe_active")).isTrue();
            assertThat(indexExists(conn, "idx_deals_source_contract_id")).isTrue();
            assertThat(flywayVersionRecorded(conn, "27")).isTrue();

            String rollbackSql = readResource("db/rollback/V27__drop_deal_renewal_source_contract.sql");
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(rollbackSql);
            }

            assertThat(v27Columns(conn)).isEmpty();
            assertThat(indexExists(conn, "uq_deals_renewal_dedupe_active")).isFalse();
            assertThat(indexExists(conn, "idx_deals_source_contract_id")).isFalse();
            assertThat(flywayVersionRecorded(conn, "27")).isFalse();
        }

        // Re-migrate cleanly after manual rollback
        flyway.migrate();
        flyway.validate();

        try (Connection conn = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            assertThat(v27Columns(conn)).containsExactlyInAnyOrder(
                    "source_contract_id", "source_term_end", "renewal_opportunity_id", "renewal_dedupe_key");
            assertThat(indexExists(conn, "uq_deals_renewal_dedupe_active")).isTrue();
            assertThat(indexExists(conn, "idx_deals_source_contract_id")).isTrue();
            assertThat(flywayVersionRecorded(conn, "27")).isTrue();
        }
    }

    private static List<String> v27Columns(Connection conn) throws Exception {
        List<String> cols = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'crm' AND table_name = 'deals'
                  AND column_name IN ('source_contract_id', 'source_term_end', 'renewal_opportunity_id', 'renewal_dedupe_key')
                """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                cols.add(rs.getString(1));
            }
        }
        return cols;
    }

    private static boolean indexExists(Connection conn, String indexName) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT count(*) FROM pg_indexes
                WHERE schemaname = 'crm' AND tablename = 'deals' AND indexname = ?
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
                "SELECT count(*) FROM crm.flyway_schema_history WHERE version = ?")) {
            ps.setString(1, version);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) == 1;
            }
        }
    }

    private static String readResource(String path) throws Exception {
        try (InputStream in = RenewalOpportunityMigrationIntegrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
