package com.opencrm.crm.fields;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** Docker-free guard for the DRG-901 saved_view migration and its rollback. */
@Tag("unit")
class SavedViewMigrationTest {

    @Test
    void v23CreatesOnlySavedViewWithAdr031D06Columns() throws IOException {
        String sql = resource("db/migration/V23__saved_view.sql");
        String body = sql.replaceAll("(?m)--.*$", "");

        assertThat(body).contains("CREATE TABLE saved_view");
        assertThat(body).contains("tenant VARCHAR(128) NOT NULL", "entity VARCHAR(32) NOT NULL",
                "owner VARCHAR(255) NOT NULL", "name VARCHAR(120) NOT NULL", "visibility VARCHAR(16) NOT NULL",
                "filter_spec TEXT NOT NULL", "sort_key VARCHAR(64)", "column_keys TEXT NOT NULL",
                "version BIGINT NOT NULL DEFAULT 0");
        assertThat(body).contains("CHECK (visibility IN ('private', 'tenant'))");
        assertThat(body).contains("CHECK (entity IN ('organization', 'contact', 'deal'))");
        assertThat(body).contains("CONSTRAINT uq_saved_view_owner_name UNIQUE (tenant, entity, owner, name)");
        assertThat(body).doesNotContain("field_definition", "field_value", "field_option", "DROP ", "ALTER TABLE");
    }

    @Test
    void rollbackDropsOnlySavedView() throws IOException {
        String sql = resource("db/rollback/V23__drop_saved_view.sql");
        String body = sql.replaceAll("(?m)--.*$", "");

        assertThat(sql).contains("DATA-DESTRUCTIVE");
        assertThat(body).contains("SET search_path TO crm", "DROP TABLE IF EXISTS saved_view");
        assertThat(body).doesNotContain("field_definition", "field_value", "field_option", "flyway_schema_history");
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = SavedViewMigrationTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(in).as(path).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
