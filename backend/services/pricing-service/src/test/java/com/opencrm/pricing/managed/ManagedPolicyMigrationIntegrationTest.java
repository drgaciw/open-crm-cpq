package com.opencrm.pricing.managed;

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
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PostgreSQL proof for V25: content is immutable, illegal transitions and self-approval are rejected,
 * and the manual rollback can be re-applied.
 */
@Tag("integration")
@Testcontainers
class ManagedPolicyMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));

    @Test
    @DisplayName("V25 rejects content edits and self-approval, then rolls back and remigrates")
    void revisionsAreImmutableAndRollbackRemigrates() throws Exception {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        migrate(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO pricing.managed_policy_revisions
                    (tenant_id, policy_key, version, status, definition_json, digest, author,
                     effective_date, expiration_date, region)
                VALUES ('tenant-it', 'SEAT', 1, 'DRAFT', '{"key":"SEAT"}'::jsonb, 'digest-1',
                        '11111111-1111-4111-8111-111111111111', DATE '2026-01-01', DATE '2027-01-01', 'US')
                """);

        assertDenied(jdbc, "UPDATE pricing.managed_policy_revisions SET definition_json = '{\"key\":\"OTHER\"}'::jsonb");
        assertDenied(jdbc, "UPDATE pricing.managed_policy_revisions SET digest = 'digest-2'");
        assertDenied(jdbc, "UPDATE pricing.managed_policy_revisions SET status = 'PUBLISHED'");
        assertDenied(jdbc, "DELETE FROM pricing.managed_policy_revisions");
        // PostgreSQL refuses TRUNCATE before running the trigger because V26 references the revision.
        assertThatThrownBy(() -> jdbc.execute("TRUNCATE TABLE pricing.managed_policy_revisions"))
                .isInstanceOf(DataAccessException.class)
                .satisfies(ex -> assertThat(((SQLException) root(ex)).getSQLState()).isEqualTo("0A000"));
        assertDenied(jdbc, "TRUNCATE TABLE pricing.managed_policy_revisions CASCADE");

        jdbc.update("UPDATE pricing.managed_policy_revisions SET status = 'SUBMITTED'");
        assertDenied(jdbc, """
                UPDATE pricing.managed_policy_revisions
                SET status = 'APPROVED', approver = author
                """);

        String rollback = new ClassPathResource("db/rollback/V25__drop_managed_policy_revisions.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        try (java.sql.Connection connection = dataSource.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute(new ClassPathResource("db/rollback/V26__drop_managed_policy_comparisons.sql")
                    .getContentAsString(StandardCharsets.UTF_8));
            statement.execute(rollback);
        }
        Integer removed = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '25'", Integer.class);
        assertThat(removed).isZero();
        assertThat(jdbc.queryForObject("SELECT to_regclass('pricing.managed_policy_revisions')", String.class)).isNull();

        migrate(dataSource);
        Integer restored = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '25' AND success = true",
                Integer.class);
        assertThat(restored).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT to_regclass('pricing.managed_policy_revisions')", String.class))
                .isNotNull();
    }

    private static void migrate(DriverManagerDataSource dataSource) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("26")
                .load()
                .migrate();
    }

    private static void assertDenied(JdbcTemplate jdbc, String sql) {
        assertThatThrownBy(() -> jdbc.execute(sql))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) root(ex)).getSQLState()).isEqualTo("42501"));
    }

    private static Throwable root(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
