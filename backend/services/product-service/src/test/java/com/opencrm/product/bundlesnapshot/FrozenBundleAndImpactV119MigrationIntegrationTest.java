package com.opencrm.product.bundlesnapshot;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-420 &amp; DRG-1063 PostgreSQL 16 Flyway V1_19 migration, {@code 42501} frozen-bundle immutability
 * trigger, single-transaction non-CASCADE {@code db/rollback/R1_19} rollback, and clean re-migration IT
 * pinned strictly to {@code .target("1.19")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-420/1063 PostgreSQL 16 V1_19 migration + 42501 frozen snapshot trigger + .target('1.19') R1_19 rollback IT")
class FrozenBundleAndImpactV119MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    private static Flyway flywayTarget119() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.19")
                .load();
    }

    @Test
    @DisplayName("V1_19 migrate -> verify 4 tables & 42501 immutability trigger -> non-CASCADE R1_19 rollback -> re-migrate pinned to .target('1.19')")
    void v119MigrateTriggerCheckRollbackAndRemigrate() throws Exception {
        Path rollbackFile = Path.of(
                "src/main/resources/db/rollback/R1_19__frozen_bundle_snapshots_and_change_impact_preview.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM product.flyway_schema_history WHERE version = '1.19';");

        flywayTarget119().migrate();

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        List<String> tables = List.of(
                "frozen_bundle_snapshots",
                "bundle_structure_repair_cases",
                "product_change_impact_previews",
                "release_readiness_discrepancies");
        for (String table : tables) {
            Integer exists = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(exists).as(table).isEqualTo(1);
        }

        // Verify 42501 trigger blocks UPDATE and DELETE on FROZEN bundle snapshots
        jdbc.update("""
                INSERT INTO product.frozen_bundle_snapshots
                (uuid, tenant_id, release_version, root_bundle_id, root_product_id, root_sku,
                 max_depth, total_node_count, structure_json, structure_digest, status, frozen_by)
                VALUES ('snap-v7-uuid', 'tenant-it', 'v7', 10, 100, 'BUNDLE-A',
                        3, 6, '{}', 'sha256:abc', 'FROZEN', 'admin-1')
                """);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE product.frozen_bundle_snapshots SET total_node_count = 8 WHERE uuid = 'snap-v7-uuid'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM product.frozen_bundle_snapshots WHERE uuid = 'snap-v7-uuid'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        // Execute manual R1_19 rollback
        jdbc.execute(rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.19'",
                Integer.class)).isZero();
        for (String table : tables) {
            Integer afterRollback = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(afterRollback).as(table).isZero();
        }

        // Clean re-migrate pinned to .target("1.19")
        var remigrated = flywayTarget119().migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.19' AND success = true",
                Integer.class)).isEqualTo(1);
    }

    private static Throwable rootCause(Throwable t) {
        Throwable curr = t;
        while (curr.getCause() != null) {
            curr = curr.getCause();
        }
        return curr;
    }
}
