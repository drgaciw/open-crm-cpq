package com.opencrm.contract.usage.persistence;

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
 * DRG-1034 / DRG-570 PostgreSQL 16 Flyway V1_45 migration, append-only 42501 trigger verification,
 * single-transaction non-CASCADE rollback ({@code db/rollback/R1_45...}), and re-migrate IT
 * pinned strictly to {@code .target("1.45")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-1034/570 PostgreSQL 16 V1_45 true-up A4 assessments & review holds migration + .target('1.45') rollback IT")
class TrueUpA4MigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    @Test
    @DisplayName("V1_45 migrate -> verify tables & append-only 42501 triggers -> non-CASCADE rollback -> re-migrate pinned to .target('1.45')")
    void v145MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/R1_45__trueup_excess_only_policy_and_correction_revisions.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.45';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract",
                POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.45")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        List<String> tables = List.of("trueup_a4_assessments", "trueup_a4_review_holds");
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table).isTrue();
        }

        UUID assessmentId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID contractId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO trueup_a4_assessments (
                    id, tenant_id, snapshot_id, snapshot_digest, contract_id, subscription_id, metric_code,
                    window_start, window_end, state, outcome, pricing_mode, policy_version, field_sources_json,
                    aggregation, rounding_rule, entitlement, tolerance_pct, tolerance_threshold,
                    peak, raw_excess, pack_size, billed_packs, billed_units, unit_rate,
                    licence_amount, amount, currency, trace_digest, assessed_by
                ) VALUES (
                    ?, ?, ?, repeat('a', 64), ?, 'sub-1', 'CORE',
                    '2026-11-01T00:00:00Z', '2026-12-01T00:00:00Z', 'FINALIZED', 'TRUE_UP_REQUIRED',
                    'EXCESS_ONLY', 1, '{"pricingMode":"DEFAULT:v1"}'::jsonb,
                    'PEAK', 'CEILING_PACK_WHOLE_UNITS', 100.0000, 5.0000, 105.0000,
                    113.0000, 8.0000, 8.0000, 1, 8.0000, 40.0000,
                    320.00, 320.00, 'USD', repeat('b', 64), 'admin-1'
                )
                """, assessmentId, tenantId, snapshotId, contractId);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE trueup_a4_assessments SET amount = 0.00 WHERE id = ?", assessmentId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM trueup_a4_assessments WHERE id = ?", assessmentId))
                .isInstanceOf(DataAccessException.class);

        UUID holdId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO trueup_a4_review_holds (
                    id, tenant_id, snapshot_id, snapshot_digest, reason_code, detail, actor
                ) VALUES (?, ?, ?, repeat('c', 64), 'DISPUTED_WINDOW_HOLD', 'Open meter dispute', 'admin-1')
                """, holdId, tenantId, UUID.randomUUID());

        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM trueup_a4_review_holds WHERE id = ?", holdId))
                .isInstanceOf(DataAccessException.class);

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " dropped").isFalse();
        }
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contract.flyway_schema_history WHERE version = '1.45'", Integer.class);
        assertThat(afterRollbackHistory).isZero();

        Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.45")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM contract.flyway_schema_history WHERE version = '1.45' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " recreated").isTrue();
        }
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'contract' AND table_name = ?
                """, Integer.class, tableName);
        return count != null && count == 1;
    }
}
