package com.opencrm.quote.lineitem;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-448 / BC-05-02. V1_23 adds {@code line_number}, {@code configuration_hash} and {@code group_name} to quote
 * lines and backfills a stable number for every existing line: active lines first in their displayed order, then
 * removed lines, so a removed line's number is never handed out again.
 */
@Tag("integration")
@Testcontainers
class QuoteLineNumberMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withMemory(256L * 1024 * 1024).withMemorySwap(256L * 1024 * 1024));
    }

    private static final String HASH = "0123456789abcdef".repeat(4);

    @Test
    void backfillsStableNumbersAndEnforcesThem() throws Exception {
        migrations("1.22").migrate();
        long quoteA = insertQuote();
        long a2 = insertLegacyLine(quoteA, 2, false);
        long a0 = insertLegacyLine(quoteA, 0, false);
        long aRemoved = insertLegacyLine(quoteA, 1, true);
        long quoteB = insertQuote();
        long b0 = insertLegacyLine(quoteB, 0, false);

        migrations(null).migrate();

        assertThat(lineNumber(a0)).isEqualTo(1);
        assertThat(lineNumber(a2)).isEqualTo(2);
        assertThat(lineNumber(aRemoved)).isEqualTo(3);
        assertThat(lineNumber(b0)).isEqualTo(1);
        assertThat(text(a0, "configuration_hash")).isNull();
        assertThat(text(a0, "group_name")).isNull();

        // A line written by a binary that predates V1_23 has no number; that stays insertable during rollout.
        long unnumbered = insertLegacyLine(quoteB, 1, false);
        assertThat(lineNumber(unnumbered)).isNull();

        long configured = insertLine(quoteA, 4, HASH, "Hardware");
        assertThat(text(configured, "configuration_hash")).isEqualTo(HASH);
        assertThat(text(configured, "group_name")).isEqualTo("Hardware");

        // Never two lines with the same number on one quote, removed lines included.
        assertThatThrownBy(() -> insertLine(quoteA, 3, null, null)).isInstanceOf(SQLException.class);
        // Numbers start at 1; a ConfigurationHash is lowercase-hex SHA-256.
        assertThatThrownBy(() -> insertLine(quoteA, 0, null, null)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertLine(quoteA, 9, HASH.toUpperCase(), null)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertLine(quoteA, 10, "g".repeat(64), null)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> insertLine(quoteA, 11, null, "g".repeat(101))).isInstanceOf(SQLException.class);
    }

    private static Flyway migrations(String target) {
        var configuration = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .cleanDisabled(false);
        if (target != null) {
            configuration.target(MigrationVersion.fromVersion(target));
        }
        return configuration.load();
    }

    private static long insertQuote() throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO quote.quotes(uuid, quote_number, name, customer_external_id) VALUES (?,?,?,?) RETURNING id")) {
            String id = UUID.randomUUID().toString();
            statement.setString(1, id);
            statement.setString(2, "Q-" + id);
            statement.setString(3, "DRG-448 synthetic");
            statement.setString(4, "synthetic-customer");
            return single(statement);
        }
    }

    private static long insertLegacyLine(long quoteId, int sortOrder, boolean deleted) throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO quote.quote_line_items(uuid, quote_id, product_external_id, list_price, sort_order, is_deleted)
                VALUES (?, ?, 'synthetic-product', 10, ?, ?) RETURNING id
                """)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setLong(2, quoteId);
            statement.setInt(3, sortOrder);
            statement.setBoolean(4, deleted);
            return single(statement);
        }
    }

    private static long insertLine(long quoteId, int lineNumber, String hash, String group) throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO quote.quote_line_items(uuid, quote_id, product_external_id, list_price, line_number,
                    configuration_hash, group_name)
                VALUES (?, ?, 'synthetic-product', 10, ?, ?, ?) RETURNING id
                """)) {
            statement.setString(1, UUID.randomUUID().toString());
            statement.setLong(2, quoteId);
            statement.setInt(3, lineNumber);
            statement.setString(4, hash);
            statement.setString(5, group);
            return single(statement);
        }
    }

    private static Integer lineNumber(long lineId) throws SQLException {
        String value = text(lineId, "line_number");
        return value == null ? null : Integer.valueOf(value);
    }

    private static String text(long lineId, String column) throws SQLException {
        try (Connection connection = connection(); PreparedStatement statement = connection.prepareStatement(
                "SELECT " + column + " FROM quote.quote_line_items WHERE id = ?")) {
            statement.setLong(1, lineId);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getString(1);
            }
        }
    }

    private static long single(PreparedStatement statement) throws SQLException {
        try (ResultSet rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
