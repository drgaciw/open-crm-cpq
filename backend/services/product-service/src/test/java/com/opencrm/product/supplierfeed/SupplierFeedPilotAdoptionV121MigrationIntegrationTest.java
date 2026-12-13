package com.opencrm.product.supplierfeed;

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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-1066, DRG-1067, DRG-1068 PostgreSQL 16 Flyway V1_21 migration, single-transaction non-CASCADE
 * {@code db/rollback/R1_21} rollback, and clean re-migration IT pinned strictly to {@code .target("1.21")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-1066/1067/1068 PostgreSQL 16 V1_21 migration + .target('1.21') R1_21 rollback IT")
class SupplierFeedPilotAdoptionV121MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    private static Flyway flywayTarget121() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.21")
                .load();
    }

    @Test
    @DisplayName("V1_21 migrate -> verify 5 tables -> non-CASCADE R1_21 rollback -> re-migrate pinned to .target('1.21')")
    void v121MigrateRollbackAndRemigrate() throws Exception {
        Path rollbackFile = Path.of(
                "src/main/resources/db/rollback/R1_21__supplier_feed_staging_pilots_and_adoption_proposals.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM product.flyway_schema_history WHERE version = '1.21';");

        flywayTarget121().migrate();

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        List<String> tables = List.of(
                "supplier_feed_batches",
                "supplier_feed_staged_draft_items",
                "product_proposals",
                "product_pilot_enrollments",
                "product_adoption_review_proposals");
        for (String table : tables) {
            Integer exists = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(exists).as(table).isEqualTo(1);
        }

        jdbc.execute(rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.21'",
                Integer.class)).isZero();
        for (String table : tables) {
            Integer afterRollback = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(afterRollback).as(table).isZero();
        }

        var remigrated = flywayTarget121().migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.21' AND success = true",
                Integer.class)).isEqualTo(1);
    }
}
