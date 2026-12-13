package com.opencrm.product.sellpermission;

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
 * DRG-418 &amp; DRG-419 PostgreSQL 16 Flyway V1_18 migration, append-only 42501 retirement trigger,
 * single-transaction non-CASCADE rollback ({@code R1_18}), and clean re-migration IT pinned strictly
 * to {@code .target("1.18")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-418/419 PostgreSQL 16 V1_18 migration + 42501 retirement trigger + .target('1.18') R1_18 rollback IT")
class CatalogGovernanceV118MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    private static Flyway flywayTarget118() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.18")
                .load();
    }

    @Test
    @DisplayName("V1_18 migrate -> verify 3 tables & 42501 immutable retirement trigger -> non-CASCADE R1_18 rollback -> re-migrate pinned to .target('1.18')")
    void v118MigrateTriggerCheckRollbackAndRemigrate() throws Exception {
        Path rollbackFile = Path.of(
                "src/main/resources/db/rollback/R1_18__catalog_sell_permissions_and_versioned_attribute_schemas.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM product.flyway_schema_history WHERE version = '1.18';");

        flywayTarget118().migrate();

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        List<String> tables = List.of(
                "product_sell_permissions", "product_retirement_records", "attribute_schema_releases");
        for (String table : tables) {
            Integer exists = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(exists).as(table).isEqualTo(1);
        }

        // Verify append-only retirement trigger blocks UPDATE & DELETE with SQLSTATE 42501
        jdbc.update("""
                INSERT INTO product.product_retirement_records (tenant_id, product_id, sku, actor_id, effective_date, reason)
                VALUES ('tenant-it', 101, 'SKU-RET-1', 'admin-1', '2026-12-12', 'End of commercial life')
                """);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE product.product_retirement_records SET reason = 'Tampered' WHERE product_id = 101"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM product.product_retirement_records WHERE product_id = 101"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        // Execute manual R1_18 rollback
        jdbc.execute(rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.18'",
                Integer.class)).isZero();
        for (String table : tables) {
            Integer afterRollback = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(afterRollback).as(table).isZero();
        }

        // Clean re-migrate pinned to .target("1.18")
        var remigrated = flywayTarget118().migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.18' AND success = true",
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
