package com.opencrm.order;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-994 / DRG-505: verifies the {@code orders} schema Flyway migrations ({@code V1_1} baseline and {@code V1_2}
 * saga/inbox/outbox tables) and their documented manual rollback scripts under {@code db/rollback}.
 */
@Tag("integration")
class OrdersBaselineMigrationIntegrationTest {

    private static final Path ROLLBACK_V1_1 = Path.of("src/main/resources/db/rollback/V1_1__drop_orders_schema.sql");
    private static final Path ROLLBACK_V1_2 = Path.of("src/main/resources/db/rollback/V1_2__drop_saga_tables.sql");
    private static final Path ROLLBACK_V1_3 = Path.of("src/main/resources/db/rollback/V1_3__drop_order_tables.sql");
    private static final Path ROLLBACK_V1_4 = Path.of("src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql");
    private static final Path ROLLBACK_V1_5 = Path.of("src/main/resources/db/rollback/V1_5__revert_audit_entries.sql");

    @Test
    void baselineCreatesTheSchemaAndNoBusinessTablesAndRollbackRemovesIt() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.1")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
            flyway.validate();
            assertThat(java.util.Arrays.stream(flyway.info().applied()).filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion())).containsExactly("1.1");
            assertThat(flyway.migrate().migrationsExecuted).as("a second run changes nothing").isZero();

            try (var connection = DriverManager.getConnection(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).containsExactly("flyway_schema_history");

                // The runbook step: the script drops the history table, then the schema, in one transaction.
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void sagaMigrationCreatesSagaInboxOutboxTablesAndRollbackRevertsToBaseline() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.2")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            flyway.validate();
            assertThat(java.util.Arrays.stream(flyway.info().applied()).filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion())).containsExactly("1.1", "1.2");
            assertThat(flyway.migrate().migrationsExecuted).as("re-running V1_2 is a no-op").isZero();

            try (var connection = DriverManager.getConnection(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );

                // Manual V1_2 rollback drops saga/inbox/outbox tables and 1.2 history row, leaving V1_1 intact.
                statement.execute(Files.readString(ROLLBACK_V1_2));
                assertThat(tables(statement)).containsExactly("flyway_schema_history");

                // Re-applying Flyway cleanly recreates V1_2.
                assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );

                // Rolling back V1_2 then V1_1 removes the orders schema cleanly without CASCADE.
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void orderMigrationCreatesOrderTablesAndRollbackRevertsToSagaBaseline() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.3")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(3);
            flyway.validate();
            assertThat(java.util.Arrays.stream(flyway.info().applied()).filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion())).containsExactly("1.1", "1.2", "1.3");
            assertThat(flyway.migrate().migrationsExecuted).as("re-running V1_3 is a no-op").isZero();

            try (var connection = DriverManager.getConnection(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );

                // Manual V1_3 rollback drops order_lines and orders without CASCADE and leaves V1_2 intact.
                statement.execute(Files.readString(ROLLBACK_V1_3));
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );

                // Re-applying Flyway cleanly recreates V1_3.
                assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
                flyway.validate();
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );

                // Rolling back V1_3 -> V1_2 -> V1_1 removes the orders schema cleanly without CASCADE.
                statement.execute(Files.readString(ROLLBACK_V1_3));
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void q2rStabilizationV14MigrateRollbackRemigrateAndFullChainRollback() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.4")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(4);
            flyway.validate();
            assertThat(java.util.Arrays.stream(flyway.info().applied()).filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion())).containsExactly("1.1", "1.2", "1.3", "1.4");
            assertThat(flyway.migrate().migrationsExecuted).as("re-running V1_4 is a no-op").isZero();

            String rollbackV14Sql = Files.readString(ROLLBACK_V1_4);
            String executableRollbackSql = rollbackV14Sql.lines()
                    .filter(line -> !line.stripLeading().startsWith("--"))
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(executableRollbackSql.toUpperCase()).doesNotContain("CASCADE");

            try (var connection = DriverManager.getConnection(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "order_cancellation_fences",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_held_replies",
                        "saga_instance",
                        "saga_step_log"
                );
                assertThat(hasColumn(statement, "saga_instance", "retry_ready_at")).isTrue();

                // Manual non-CASCADE V1_4 rollback reverts cleanly to V1_3
                statement.execute(rollbackV14Sql);
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_instance",
                        "saga_step_log"
                );
                assertThat(hasColumn(statement, "saga_instance", "retry_ready_at")).isFalse();

                // Re-running Flyway pinned to 1.4 cleanly re-applies V1_4
                Flyway remigrate = Flyway.configure()
                        .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.4")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(hasColumn(statement, "saga_instance", "retry_ready_at")).isTrue();
                assertThat(tables(statement)).contains("order_cancellation_fences", "saga_held_replies");

                // Full chain rollback V1_4 -> V1_3 -> V1_2 -> V1_1 removes orders schema without CASCADE
                statement.execute(rollbackV14Sql);
                statement.execute(Files.readString(ROLLBACK_V1_3));
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void auditEntriesV15MigrateRollbackRemigrateAndFullChainRollback() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.5")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(5);
            flyway.validate();
            assertThat(java.util.Arrays.stream(flyway.info().applied()).filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion())).containsExactly("1.1", "1.2", "1.3", "1.4", "1.5");
            assertThat(flyway.migrate().migrationsExecuted).as("re-running V1_5 is a no-op").isZero();

            String rollbackV15Sql = Files.readString(ROLLBACK_V1_5);
            String executableRollbackSql = rollbackV15Sql.lines()
                    .filter(line -> !line.stripLeading().startsWith("--"))
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(executableRollbackSql.toUpperCase()).doesNotContain("CASCADE");

            try (var connection = DriverManager.getConnection(
                    database.getJdbcUrl(), database.getUsername(), database.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).containsExactly(
                        "audit_entries",
                        "flyway_schema_history",
                        "order_cancellation_fences",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_held_replies",
                        "saga_instance",
                        "saga_step_log"
                );

                // Verify append-only triggers reject UPDATE and DELETE on orders.audit_entries
                statement.execute("""
                        INSERT INTO orders.audit_entries
                            (uuid, tenant_id, aggregate_type, aggregate_id, principal, action, details, occurred_at, previous_hash, entry_hash)
                        VALUES
                            ('11111111-1111-4111-8111-111111111111', 't-1', 'Q2R_SAGA', 's-1', 'ops-1', 'SAGA_MANUAL_RESUME', '{}', NOW(),
                             '0000000000000000000000000000000000000000000000000000000000000000',
                             'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa')
                        """);
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        statement.executeUpdate("UPDATE orders.audit_entries SET action = 'TAMPERED'"))
                        .hasMessageContaining("append-only");
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        statement.executeUpdate("DELETE FROM orders.audit_entries"))
                        .hasMessageContaining("append-only");

                // Manual non-CASCADE V1_5 rollback reverts cleanly to V1_4
                statement.execute(rollbackV15Sql);
                assertThat(tables(statement)).containsExactly(
                        "flyway_schema_history",
                        "order_cancellation_fences",
                        "order_lines",
                        "orders",
                        "outbox_events",
                        "processed_events",
                        "saga_held_replies",
                        "saga_instance",
                        "saga_step_log"
                );

                // Re-running Flyway pinned to 1.5 cleanly re-applies V1_5
                Flyway remigrate = Flyway.configure()
                        .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.5")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(tables(statement)).contains("audit_entries");

                // Full chain rollback V1_5 -> V1_4 -> V1_3 -> V1_2 -> V1_1 removes orders schema without CASCADE
                statement.execute(rollbackV15Sql);
                statement.execute(Files.readString(ROLLBACK_V1_4));
                statement.execute(Files.readString(ROLLBACK_V1_3));
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    private static boolean hasColumn(Statement statement, String tableName, String columnName) throws Exception {
        var rs = statement.executeQuery(
                "select count(*) from information_schema.columns where table_schema = 'orders' "
                        + "and table_name = '" + tableName + "' and column_name = '" + columnName + "'");
        rs.next();
        return rs.getInt(1) == 1;
    }

    private static List<String> tables(Statement statement) throws Exception {
        var rs = statement.executeQuery(
                "select table_name from information_schema.tables where table_schema = 'orders' order by 1");
        List<String> names = new ArrayList<>();
        while (rs.next()) {
            names.add(rs.getString(1));
        }
        return names;
    }
}
