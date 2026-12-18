package com.opencrm.product.launchreadiness;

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
 * DRG-1064 &amp; DRG-1065 PostgreSQL 16 Flyway V1_20 migration, {@code 42501} append-only audit triggers
 * on launch readiness evidence and verdicts, single-transaction non-CASCADE {@code db/rollback/R1_20} rollback,
 * and clean re-migration IT pinned strictly to {@code .target("1.20")}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-1064/1065 PostgreSQL 16 V1_20 migration + 42501 append-only triggers + .target('1.20') R1_20 rollback IT")
class LaunchReadinessAndFamilyOfferV120MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    private static Flyway flywayTarget120() {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("product")
                .defaultSchema("product")
                .locations("classpath:db/migration")
                .target("1.20")
                .load();
    }

    @Test
    @DisplayName("V1_20 migrate -> verify 5 tables & 42501 immutability triggers -> non-CASCADE R1_20 rollback -> re-migrate pinned to .target('1.20')")
    void v120MigrateTriggerCheckRollbackAndRemigrate() throws Exception {
        Path rollbackFile = Path.of(
                "src/main/resources/db/rollback/R1_20__launch_readiness_and_family_variant_channel_offers.sql");
        String rollbackSql = Files.readString(rollbackFile, StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
        assertThat(rollbackSql).contains("DELETE FROM product.flyway_schema_history WHERE version = '1.20';");

        flywayTarget120().migrate();

        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        List<String> tables = List.of(
                "launch_readiness_check_evidence",
                "launch_readiness_verdicts",
                "product_families",
                "product_sellable_variants",
                "product_channel_offers");
        for (String table : tables) {
            Integer exists = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(exists).as(table).isEqualTo(1);
        }

        // Verify 42501 append-only trigger on launch_readiness_check_evidence
        jdbc.update("""
                INSERT INTO product.launch_readiness_check_evidence
                (uuid, tenant_id, release_id, release_digest, target_sku, market, channel, locale,
                 check_category, status, owner_id, recorded_by)
                VALUES ('ev-1', 'tenant-it', 'rel-1', 'D1', 'SKU-1', 'US', 'DIRECT', 'en-US',
                        'PRICE_BOOK', 'PASS', 'owner-1', 'admin-1')
                """);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE product.launch_readiness_check_evidence SET status = 'FAIL' WHERE uuid = 'ev-1'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM product.launch_readiness_check_evidence WHERE uuid = 'ev-1'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        // Verify 42501 append-only trigger on launch_readiness_verdicts
        jdbc.update("""
                INSERT INTO product.launch_readiness_verdicts
                (uuid, tenant_id, release_id, release_digest, scope_key, market, channel, locale,
                 proposer_id, reviewer_id, verdict_status, completeness_percent, proposal_score, verdict_signature)
                VALUES ('vd-1', 'tenant-it', 'rel-1', 'D1', 'US|DIRECT|en-US', 'US', 'DIRECT', 'en-US',
                        'proposer-1', 'reviewer-2', 'APPROVED', 100.00, 95, 'sig-d1')
                """);
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE product.launch_readiness_verdicts SET verdict_status = 'REJECTED' WHERE uuid = 'vd-1'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));
        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM product.launch_readiness_verdicts WHERE uuid = 'vd-1'"))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        // Execute manual R1_20 rollback
        jdbc.execute(rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.20'",
                Integer.class)).isZero();
        for (String table : tables) {
            Integer afterRollback = jdbc.queryForObject(
                    "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'product' AND table_name = ?",
                    Integer.class, table);
            assertThat(afterRollback).as(table).isZero();
        }

        // Clean re-migrate pinned to .target("1.20")
        var remigrated = flywayTarget120().migrate();
        assertThat(remigrated.migrationsExecuted).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM product.flyway_schema_history WHERE version = '1.20' AND success = true",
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
