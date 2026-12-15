package com.opencrm.configuration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Exercises the four configurable schemas and pricing's fixed schema in one isolated database. */
@Tag("integration")
@Testcontainers
class ServiceSchemaIsolationIntegrationTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withDatabaseName("opencrm");
    }

    /** Every base table in schema contract, including assets and the asset history. */
    private static final List<String> CONTRACT_TABLES = List.of(
            "amendment_application_units",
            "amendment_commercial_envelopes",
            "amendment_document_events",
            "amendment_document_lines",
            "amendment_document_revisions",
            "amendment_documents",
            "amendment_operation_receipts",
            "amendment_queue_assignments",
            "applied_quote_acceptances",
            "asset_activation_receipts",
            "asset_history",
            "asset_history_replay_events",
            "asset_lifecycle_changes",
            "assets",
            // V1_31 rated usage and true-up audit entries.
            "audit_entries",
            // V1_31 capacity true-up assessments.
            "capacity_trueup_assessments",
            // V1_44_3_1 recorded minimum-spend agreements (DRG-1060).
            "commitment_agreements",
            // V1_44_3 minimum-spend settlements and source claims (DRG-1060).
            "commitment_settlements",
            "commitment_source_claims",
            "contract_lines",
            // V1_26 contract obligations (DRG-463).
            "contract_obligations",
            "contract_owners",
            "contract_ownership_audit",
            // V1_34 contract renewal settings and their audit rows.
            "contract_renewal_settings",
            "contract_renewal_settings_audit",
            "contracts",
            "document_apply_ledger",
            "flyway_schema_history",
            "fulfilment_requests",
            // V1_30 usage meter definitions.
            "meter_definitions",
            // V1_35 meter reading disputes.
            "meter_reading_disputes",
            "outbox_events",
            "perpetual_licence_surrenders",
            "processed_events",
            // V1_31 rated usage periods.
            "rated_usage_periods",
            "renewal_eligibility_publications",
            // V1_29 renewal opportunities.
            "renewal_opportunities",
            "renewal_policy_record",
            // V1_22 signature envelopes (DRG-457).
            "signature_envelope_events",
            "signature_envelopes",
            "subscription_ingest_audits",
            "subscription_rate_periods",
            "subscriptions",
            // V1_45 true-up assessments and review holds.
            "trueup_a4_assessments",
            "trueup_a4_review_holds",
            // V1_35 frozen true-up meter snapshots and their readings.
            "trueup_meter_snapshot_readings",
            "trueup_meter_snapshots",
            // V1_30 usage records.
            "usage_records",
            "verified_trueup_ledger",
            "verified_trueup_terms");

    /** Counts are the versioned scripts in each module's {@code db/migration} folder. */
    private static final List<Service> SERVICES = List.of(
            counted("configuration-engine", "configuration", "configuration_sessions"),
            counted("approval-routing", "approval", "approval_requests"),
            counted("document-generation", "document", "document_generation_jobs"),
            counted("contract-asset-management", "contract", "subscriptions"));

    @Test
    void defaultSchemasKeepTablesOutboxesAndHistoriesSeparate() throws Exception {
        // Pricing fixes its search path, so it cannot join the legacy public-schema override matrix.
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("pricing").defaultSchema("pricing")
                .locations("filesystem:" + resources("pricing-service").resolve("db/migration").toAbsolutePath())
                .load().migrate();
        for (Service service : SERVICES) {
            StandardEnvironment config = configuration(service, Map.of());
            assertThat(config.getProperty("spring.datasource.url"))
                    .contains("/opencrm?currentSchema=" + service.schema());
            // #1327 rekeyed the YAML map entry to "[default_schema]", which flattens to this name.
            assertThat(config.getProperty("spring.jpa.properties.hibernate[default_schema]"))
                    .isEqualTo(service.schema());
            Flyway flyway = flyway(service, config);
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(service.migrations());
            flyway.validate();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            try (Connection connection = connection(config); var statement = connection.createStatement()) {
                try (var result = statement.executeQuery("SELECT count(*) FROM " + service.table())) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isZero();
                }
                statement.executeUpdate("INSERT INTO outbox_events "
                        + "(uuid, aggregate_type, aggregate_id, event_type, payload) "
                        + "VALUES ('schema-probe', 'probe', '1', 'probe', '{}')");
                try (var result = statement.executeQuery("SELECT count(*) FROM outbox_events")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(1);
                }
                try (var result = statement.executeQuery(
                        "SELECT count(*) FROM flyway_schema_history WHERE success AND type = 'SQL'")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isEqualTo(service.migrations());
                }
                if ("contract".equals(service.schema())) {
                    assertContractInventory(statement);
                }
            }
        }
        try (Connection connection = POSTGRES.createConnection(""); var statement = connection.createStatement()) {
            // DRG-1057: the release evidence table belongs to pricing, never CONTRACT_TABLES.
            try (var result = statement.executeQuery("SELECT table_schema FROM information_schema.tables "
                    + "WHERE table_type = 'BASE TABLE' AND table_name = 'release_check_runs'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("pricing");
                assertThat(result.next()).isFalse();
            }
            try (var result = statement.executeQuery("SELECT count(*) FROM information_schema.tables "
                    + "WHERE table_schema = 'public' AND table_name IN ('outbox_events', 'flyway_schema_history')")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getInt(1)).isZero();
            }
            // In the shared database, these document and asset tables belong only in schema contract.
            List<String> leaked = new ArrayList<>();
            try (var result = statement.executeQuery("SELECT table_schema || '.' || table_name FROM information_schema.tables "
                    + "WHERE table_schema <> 'contract' "
                    + "AND table_name IN ('signature_envelopes', 'signature_envelope_events', "
                    + "'asset_activation_receipts', 'asset_history_replay_events')")) {
                while (result.next()) {
                    leaked.add(result.getString(1));
                }
            }
            assertThat(leaked).isEmpty();
        }
    }

    @Test
    void legacyDatabaseAndPublicSchemaOverridesPreserveExistingDataAndHistory() throws Exception {
        for (Service service : SERVICES) {
            String database = "cpq_" + service.schema();
            createDatabase(database);
            StandardEnvironment config = configuration(service, Map.of("DB_NAME", database, "DB_SCHEMA", "public"));
            // #1327 rekeyed the YAML map entry to "[default_schema]", which flattens to this name.
            assertThat(config.getProperty("spring.jpa.properties.hibernate[default_schema]")).isEqualTo("public");
            Flyway flyway = flyway(service, config);
            flyway.migrate();
            try (Connection connection = connection(config); var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO outbox_events "
                        + "(uuid, aggregate_type, aggregate_id, event_type, payload) "
                        + "VALUES ('existing-data', 'legacy', '1', 'legacy', '{}')");
            }
            Flyway restarted = flyway(service, configuration(service,
                    Map.of("DB_NAME", database, "DB_SCHEMA", "public")));
            restarted.validate();
            assertThat(restarted.migrate().migrationsExecuted).isZero();
            try (Connection connection = connection(config); var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT aggregate_type FROM outbox_events WHERE uuid = 'existing-data'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("legacy");
            }
        }
    }

    @Test
    void nonEmptySchemaWithoutHistoryFailsInsteadOfSilentlyBaselining() throws Exception {
        for (Service service : SERVICES) {
            String schema = service.schema() + "_unmanaged";
            StandardEnvironment config = configuration(service, Map.of("DB_SCHEMA", schema));
            try (Connection connection = POSTGRES.createConnection(""); var statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA " + schema);
                statement.execute("CREATE TABLE " + schema + ".existing_data (id INTEGER)");
            }
            assertThatThrownBy(() -> flyway(service, config).migrate())
                    .isInstanceOf(FlywayException.class).hasMessageContaining("non-empty");
        }
    }

    private static void assertContractInventory(Statement statement) throws Exception {
        List<String> versions = new ArrayList<>();
        try (var result = statement.executeQuery(
                "SELECT version FROM flyway_schema_history WHERE success AND type = 'SQL' ORDER BY installed_rank")) {
            while (result.next()) {
                versions.add(result.getString(1));
            }
        }
        assertThat(versions).containsExactlyElementsOf(migrationVersions("contract-asset-management"));
        assertThat(versions).doesNotContain("1.9");
        List<String> tables = new ArrayList<>();
        try (var result = statement.executeQuery(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = 'contract' AND table_type = 'BASE TABLE' ORDER BY table_name")) {
            while (result.next()) {
                tables.add(result.getString(1));
            }
        }
        assertThat(tables).containsExactlyElementsOf(CONTRACT_TABLES);

        List<String> replayColumns = new ArrayList<>();
        try (var result = statement.executeQuery(
                "SELECT column_name || ':' || data_type || ':' || is_nullable FROM information_schema.columns "
                        + "WHERE table_schema = 'contract' AND table_name = 'amendment_application_units' "
                        + "AND column_name IN ('attempt_pin_fingerprint', 'attempt_revision_no', 'block_reason') "
                        + "ORDER BY column_name")) {
            while (result.next()) replayColumns.add(result.getString(1));
        }
        assertThat(replayColumns).containsExactly(
                "attempt_pin_fingerprint:character varying:YES", "attempt_revision_no:integer:YES",
                "block_reason:character varying:YES");

        List<String> replayConstraints = new ArrayList<>();
        try (var result = statement.executeQuery(
                "SELECT conname FROM pg_constraint WHERE conrelid = 'contract.amendment_application_units'::regclass "
                        + "AND conname IN ('chk_apply_attempt_pin', 'chk_apply_attempt_revision') ORDER BY conname")) {
            while (result.next()) replayConstraints.add(result.getString(1));
        }
        assertThat(replayConstraints).containsExactly("chk_apply_attempt_pin", "chk_apply_attempt_revision");
    }

    private static void createDatabase(String name) throws Exception {
        try (Connection connection = POSTGRES.createConnection(""); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
    }

    private static Connection connection(StandardEnvironment config) throws Exception {
        return DriverManager.getConnection(config.getRequiredProperty("spring.datasource.url"),
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static Flyway flyway(Service service, StandardEnvironment config) {
        return Flyway.configure()
                .dataSource(config.getRequiredProperty("spring.datasource.url"), POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema(config.getRequiredProperty("spring.flyway.default-schema"))
                .schemas(config.getRequiredProperty("spring.flyway.schemas"))
                .baselineOnMigrate(config.getRequiredProperty("spring.flyway.baseline-on-migrate", Boolean.class))
                .locations("filesystem:" + resources(service.module()).resolve("db/migration").toAbsolutePath())
                .load();
    }

    private static StandardEnvironment configuration(Service service, Map<String, Object> overrides) {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(resources(service.module()).resolve("application.yml")));
        var environment = new StandardEnvironment();
        // Test only explicit overrides; developer shell environment must not redirect test connections.
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addLast(new PropertiesPropertySource("application", yaml.getObject()));
        environment.getPropertySources().addFirst(new MapPropertySource("container", Map.of(
                "DB_HOST", POSTGRES.getHost(), "DB_PORT", POSTGRES.getMappedPort(5432))));
        environment.getPropertySources().addFirst(new MapPropertySource("overrides", overrides));
        return environment;
    }

    private static Service counted(String module, String schema, String table) {
        return new Service(module, schema, table, migrationVersions(module).size());
    }

    /**
     * Versions of {@code V*__*.sql} in the module's {@code src/main/resources/db/migration}.
     * That folder is what the service loads as {@code classpath:db/migration}. These modules are
     * not on this test's classpath, so the scripts are read from the same directory passed to Flyway.
     */
    private static List<String> migrationVersions(String module) {
        Path directory = resources(module).resolve("db/migration");
        try (var paths = Files.list(directory)) {
            return paths.filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.startsWith("V") && name.contains("__") && name.endsWith(".sql"))
                    .map(name -> name.substring(1, name.indexOf("__")).replace('_', '.'))
                    .map(MigrationVersion::fromVersion)
                    .sorted()
                    .map(migrationVersion -> migrationVersion.getVersion())
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot read migrations for " + module, ex);
        }
    }

    private static Path resources(String module) {
        Path directory = Path.of("").toAbsolutePath();
        while (directory != null) {
            Path services = directory.resolve("services");
            if (Files.isDirectory(services.resolve("configuration-engine"))) {
                return services.resolve(module).resolve("src/main/resources");
            }
            directory = directory.getParent();
        }
        throw new IllegalStateException("Run from the backend Maven reactor or one of its service modules");
    }

    private record Service(String module, String schema, String table, int migrations) { }
}
