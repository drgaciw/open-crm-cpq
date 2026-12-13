package com.opencrm.quote.release;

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
 * DRG-421 / DRG-576 / DRG-599 PostgreSQL 16 Flyway V1_34 migration, append-only 42501 trigger verification,
 * single-transaction non-CASCADE rollback, and re-migrate integration test pinned strictly to {@code .target("1.34")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-421/576/599 PostgreSQL 16 V1_34 release binding & relationship dispute migration + .target('1.34') rollback IT")
class ReleaseBindingAndDisputeMigrationIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    @Test
    @DisplayName("V1_34 migrate -> verify 6 tables & append-only 42501 triggers -> non-CASCADE rollback -> re-migrate pinned to .target('1.34')")
    void v133MigrateRollbackAndRemigrateCleanly() throws Exception {
        String rollbackSql = new ClassPathResource("db/rollback/R1_34__release_binding_and_continuation_relationship_disputes.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql).doesNotContainIgnoringCase("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM flyway_schema_history WHERE version = '1.34';");

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.34")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        List<String> tables = List.of(
                "commercial_releases",
                "commercial_release_transitions",
                "quote_revision_release_bindings",
                "continuation_relationship_decisions",
                "amendment_mapping_disputes",
                "amendment_mapping_dispute_history");
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table).isTrue();
        }

        UUID transitionId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO quote.commercial_release_transitions (
                    id, tenant_id, environment, release_key, previous_active_release_key,
                    transition_type, actor_id, idempotency_key
                ) VALUES (?, 'tenant-a', 'prod', 'v8', 'v7', 'PROMOTE', 'approver-1', 'idem-promote-v8')
                """, transitionId);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE quote.commercial_release_transitions SET release_key = 'v9' WHERE id = ?", transitionId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM quote.commercial_release_transitions WHERE id = ?", transitionId))
                .isInstanceOf(DataAccessException.class);

        UUID historyId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO quote.amendment_mapping_dispute_history (
                    id, tenant_id, amendment_id, line_number, event_type,
                    actor_id, actor_role, mapping_version, previous_target_sku, target_sku, reason
                ) VALUES (?, 'tenant-a', 'AMD-1', 2, 'DISPUTED',
                          'sales-1', 'CPQ.User', 'map-v1', 'SKU-OLD', 'SKU-NEW', 'Wrong bundle tier')
                """, historyId);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE quote.amendment_mapping_dispute_history SET reason = 'tampered' WHERE id = ?", historyId))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM quote.amendment_mapping_dispute_history WHERE id = ?", historyId))
                .isInstanceOf(DataAccessException.class);

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(rollbackSql);
        }

        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " dropped").isFalse();
        }
        Integer afterRollbackHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.34'", Integer.class);
        assertThat(afterRollbackHistory).isZero();
        Integer pooledInputsHistory = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.33' AND success = true",
                Integer.class);
        assertThat(pooledInputsHistory).isEqualTo(1);
        assertThat(tableExists(jdbc, "pool_bundle_catalog")).isTrue();

        Flyway.configure()
                .dataSource(ds)
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target("1.34")
                .load()
                .migrate();

        Integer afterRemigrate = jdbc.queryForObject(
                "SELECT COUNT(*) FROM quote.flyway_schema_history WHERE version = '1.34' AND success = true",
                Integer.class);
        assertThat(afterRemigrate).isEqualTo(1);
        for (String table : tables) {
            assertThat(tableExists(jdbc, table)).as(table + " recreated").isTrue();
        }
    }

    private static boolean tableExists(JdbcTemplate jdbc, String tableName) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.tables
                WHERE table_schema = 'quote' AND table_name = ?
                """, Integer.class, tableName);
        return count != null && count == 1;
    }
}
