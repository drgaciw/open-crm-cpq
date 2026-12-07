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
 * DRG-994 AC-2: the baseline migration creates the {@code orders} schema and no business table, runs once, and the
 * documented manual rollback ({@code db/rollback}) removes the schema again.
 */
@Tag("integration")
class OrdersBaselineMigrationIntegrationTest {

    private static final Path ROLLBACK = Path.of("src/main/resources/db/rollback/V1_1__drop_orders_schema.sql");

    @Test
    void baselineCreatesTheSchemaAndNoBusinessTablesAndRollbackRemovesIt() throws Exception {
        try (var database = new PostgreSQLContainer<>("postgres:16-alpine")) {
            database.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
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
                statement.execute(Files.readString(ROLLBACK));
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
