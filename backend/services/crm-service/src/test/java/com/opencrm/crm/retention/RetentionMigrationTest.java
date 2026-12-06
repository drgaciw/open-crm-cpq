package com.opencrm.crm.retention;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** Docker-free guard for the DRG-313 migration: new tables only, nothing deleted, audit trail untouched. */
@Tag("unit")
class RetentionMigrationTest {

    @Test
    void v25AddsOnlyTheRetentionAndHoldTables() throws IOException {
        String body = resource("db/migration/V25__retention_policy_and_legal_hold.sql").replaceAll("(?m)--.*$", "");

        assertThat(body).contains("CREATE TABLE retention_policy", "CREATE TABLE legal_hold",
                "CONSTRAINT uq_retention_policy_tenant_type UNIQUE (tenant, record_type)",
                "CHECK (retention_days BETWEEN 1 AND 3650)",
                "CHECK (record_type IN ('CONTACT', 'ORGANIZATION', 'DEAL', 'LEAD'))",
                "CREATE UNIQUE INDEX uq_legal_hold_active ON legal_hold (tenant, record_type, record_id) "
                        + "WHERE released_at IS NULL",
                "BEFORE DELETE ON legal_hold", "BEFORE UPDATE ON legal_hold",
                // A NULL reason would make the CHECK evaluate to NULL, which PostgreSQL accepts.
                "AND release_reason IS NOT NULL AND length(btrim(release_reason)) > 0");
        assertThat(body.toUpperCase()).doesNotContain("DELETE FROM", "TRUNCATE", "DROP ", "ALTER TABLE",
                "INSERT INTO", "AUDIT_ENTRIES");
        assertThat(body).doesNotContainPattern("(?im)^\\s*UPDATE\\s");
    }

    @Test
    void rollbackDropsOnlyTheV25Objects() throws IOException {
        String sql = resource("db/rollback/V25__drop_retention_policy_and_legal_hold.sql");
        String body = sql.replaceAll("(?m)--.*$", "");

        assertThat(sql).contains("DATA-DESTRUCTIVE");
        assertThat(body).contains("SET search_path TO crm", "DROP TABLE IF EXISTS legal_hold",
                "DROP TABLE IF EXISTS retention_policy");
        assertThat(body).doesNotContain("audit_entries", "saved_view", "flyway_schema_history");
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = RetentionMigrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
