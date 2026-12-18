package com.opencrm.contract.renewal;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Path;
import java.sql.Connection;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies CAM Flyway {@code V1_29__create_renewal_opportunities.sql} and manual rollback
 * {@code db/rollback/V1_29__drop_renewal_opportunities.sql} on PostgreSQL 16 (migrate -> rollback -> re-migrate).
 */
@Tag("integration")
@Testcontainers
class RenewalOpportunityMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @Test
    void migratesRollsBackAndRemigratesV129Cleanly() throws Exception {
        String url = POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract";
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS contract");

        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .schemas("contract")
                .defaultSchema("contract")
                .locations("classpath:db/migration")
                .target("1.29")
                .load();

        flyway.migrate();

        assertThat(tableExists(jdbc, "renewal_opportunities")).isTrue();
        assertThat(indexExists(jdbc, "uq_renewal_opportunities_open")).isTrue();
        assertThat(indexExists(jdbc, "idx_renewal_opportunities_tenant_contract")).isTrue();
        assertThat(historyVersionCount(jdbc, "1.29")).isEqualTo(1);

        Path rollbackPath = Path.of("src/main/resources/db/rollback/V1_29__drop_renewal_opportunities.sql");
        assertThat(rollbackPath).exists();
        try (Connection conn = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(conn, new FileSystemResource(rollbackPath));
        }

        assertThat(tableExists(jdbc, "renewal_opportunities")).isFalse();
        assertThat(historyVersionCount(jdbc, "1.29")).isZero();

        flyway.migrate();

        assertThat(tableExists(jdbc, "renewal_opportunities")).isTrue();
        assertThat(indexExists(jdbc, "uq_renewal_opportunities_open")).isTrue();
        assertThat(historyVersionCount(jdbc, "1.29")).isEqualTo(1);
    }

    private static boolean tableExists(JdbcTemplate jdbc, String table) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'contract' AND table_name = ?
                )
                """, Boolean.class, table);
        return Boolean.TRUE.equals(exists);
    }

    private static boolean indexExists(JdbcTemplate jdbc, String index) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM pg_indexes
                    WHERE schemaname = 'contract' AND indexname = ?
                )
                """, Boolean.class, index);
        return Boolean.TRUE.equals(exists);
    }

    private static int historyVersionCount(JdbcTemplate jdbc, String version) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM contract.flyway_schema_history WHERE version = ?",
                Integer.class, version);
        return count == null ? 0 : count;
    }
}
