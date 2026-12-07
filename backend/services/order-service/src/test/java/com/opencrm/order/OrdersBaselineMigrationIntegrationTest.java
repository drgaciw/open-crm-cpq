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
