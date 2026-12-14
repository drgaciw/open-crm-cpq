package com.opencrm.contract.documents;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-978: V1_27 to V1_28 upgrade on populated data, and the manual rollback refusal and success. */
@Tag("integration")
@Testcontainers
class AmendmentLifecycleTenantUpgradeIntegrationTest {

    private static final String SCHEMA = "contract";
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String CONSTRAINT = """
            SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'uq_amendment_document_lifecycle'
            """;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @Test
    void upgradeKeepsPopulatedRowsThenRollbackRefusesWhileTenantsShareAnIdAndSucceedsOnceTheyDoNot() throws Exception {
        migrate("1.27");
        String url = POSTGRES.getJdbcUrl();
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA,
                POSTGRES.getUsername(), POSTGRES.getPassword()));
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID contractA = contract(jdbc, tenantA, "UP-A");
        UUID contractB = contract(jdbc, tenantB, "UP-B");
        document(jdbc, tenantA, contractA, UUID.randomUUID());
        document(jdbc, tenantB, contractB, UUID.randomUUID());
        assertThat(jdbc.queryForObject(CONSTRAINT, String.class)).isEqualTo("UNIQUE (lifecycle_change_id)");

        migrate("1.28");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM amendment_documents", Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject(CONSTRAINT, String.class)).contains("tenant_id", "lifecycle_change_id");

        // The same lifecycle id in a second tenant is now allowed; inside one tenant it is still refused.
        UUID shared = UUID.randomUUID();
        document(jdbc, tenantA, contractA, shared);
        UUID second = document(jdbc, tenantB, contractB, shared);
        assertThatThrownBy(() -> document(jdbc, tenantA, contractA, shared))
                .hasMessageContaining("uq_amendment_document_lifecycle");

        String rollback = new String(getClass().getResourceAsStream(
                "/db/rollback/V1_28__restore_global_amendment_lifecycle_unique.sql").readAllBytes(), StandardCharsets.UTF_8);
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute(rollback)).hasMessageContaining("rollback refused");
            statement.execute("ROLLBACK");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM amendment_documents", Long.class)).isEqualTo(4L);
            assertThat(jdbc.queryForObject(CONSTRAINT, String.class)).contains("tenant_id");

            jdbc.update("UPDATE amendment_documents SET lifecycle_change_id = ? WHERE id = ?", UUID.randomUUID(), second);
            statement.execute(rollback);
            assertThat(jdbc.queryForObject(CONSTRAINT, String.class)).isEqualTo("UNIQUE (lifecycle_change_id)");
        }
    }

    private static void migrate(String target) {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(SCHEMA)
                .defaultSchema(SCHEMA)
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private static UUID contract(JdbcTemplate jdbc, UUID tenant, String number) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO contracts(id, tenant_id, contract_number, customer_account_id, term_model,
                    start_date, end_date, status, last_executed_seq, created_by)
                VALUES (?, ?, ?, ?, 'TERMED', ?, ?, 'ACTIVE', 0, 'upgrade-test')
                """, id, tenant, number, UUID.randomUUID(), Date.valueOf(LocalDate.of(2026, 1, 1)),
                Date.valueOf(LocalDate.of(2026, 12, 31)));
        return id;
    }

    private static UUID document(JdbcTemplate jdbc, UUID tenant, UUID contract, UUID lifecycle) {
        UUID id = UUID.randomUUID();
        // The current-revision foreign key is deferred, so the document and its revision commit together.
        new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()))
                .executeWithoutResult(_ -> {
                    jdbc.update("""
                            INSERT INTO amendment_documents(id, tenant_id, contract_id, lifecycle_change_id,
                                lifecycle_change_revision, intent, initiation_trigger, provisional_number,
                                document_kind, status, current_revision_no, signature_policy, action_date,
                                contract_effective_date, currency_code, tcv_delta, arr_delta, one_time_total, credit_total,
                                content_digest, evidence_class, legal_hold, is_deleted, created_by)
                            VALUES (?, ?, ?, ?, 1, 'AMEND', 'MANUAL', ?, 'AMENDMENT', 'DRAFT', 1, 'NOT_REQUIRED',
                                ?, ?, 'USD', 0, 0, 0, 0, ?, 'STANDARD', false, false, 'upgrade-test')
                            """, id, tenant, contract, lifecycle, "P-" + id, Date.valueOf(LocalDate.of(2026, 1, 1)),
                            Date.valueOf(LocalDate.of(2026, 1, 1)), DIGEST);
                    jdbc.update("""
                            INSERT INTO amendment_document_revisions(document_id, revision_no, tenant_id,
                                lifecycle_change_revision, target_quote_id, content_digest, inputs_snapshot_ref,
                                status_at_close, created_by)
                            VALUES (?, 1, ?, 1, ?, ?, 'snap', 'OPEN', 'upgrade-test')
                            """, id, tenant, UUID.randomUUID(), DIGEST);
                });
        return id;
    }
}
