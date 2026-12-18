package com.opencrm.quote.quote;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-996 PostgreSQL 16 integration proof for {@code V1_30__quote_price_stale.sql}
 * and its manual non-CASCADE rollback {@code db/rollback/V1_30__drop_quote_price_stale.sql}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-996 V1_30 quote price_stale migration, persistence, and non-CASCADE rollback")
class QuotePriceStaleMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @Test
    void v130MigratesPersistsPriceStaleRollsBackWithoutCascadeAndRemigrates() throws Exception {
        migrations("1.30").migrate();

        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            assertThat(hasPriceStaleColumn(connection)).isTrue();

            // Verify default is FALSE, persists TRUE, and clears back to FALSE
            String uuid = UUID.randomUUID().toString();
            String quoteNumber = "Q-V130-" + uuid.substring(0, 8);
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO quote.quotes (uuid, quote_number, name, customer_external_id, status, deal_type)
                    VALUES (?, ?, 'V130 Quote', 'cust-1', 'DRAFT', 'NEW')
                    """)) {
                insert.setString(1, uuid);
                insert.setString(2, quoteNumber);
                assertThat(insert.executeUpdate()).isEqualTo(1);
            }

            assertThat(readPriceStale(connection, quoteNumber)).isFalse();

            try (PreparedStatement markStale = connection.prepareStatement(
                    "UPDATE quote.quotes SET price_stale = TRUE WHERE quote_number = ?")) {
                markStale.setString(1, quoteNumber);
                assertThat(markStale.executeUpdate()).isEqualTo(1);
            }
            assertThat(readPriceStale(connection, quoteNumber)).isTrue();

            try (PreparedStatement clearStale = connection.prepareStatement(
                    "UPDATE quote.quotes SET price_stale = FALSE WHERE quote_number = ?")) {
                clearStale.setString(1, quoteNumber);
                assertThat(clearStale.executeUpdate()).isEqualTo(1);
            }
            assertThat(readPriceStale(connection, quoteNumber)).isFalse();

            // Execute manual non-CASCADE rollback script
            String rollbackSql = Files.readString(rollbackScript());
            assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
            try (Statement st = connection.createStatement()) {
                st.execute(rollbackSql);
            }

            assertThat(hasPriceStaleColumn(connection)).isFalse();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.30'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }

            // Re-migrate cleanly to dot-notation 1.30
            migrations("1.30").migrate();
            assertThat(hasPriceStaleColumn(connection)).isTrue();
            assertThat(readPriceStale(connection, quoteNumber)).isFalse();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.30' AND success = true")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    private static boolean hasPriceStaleColumn(Connection connection) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'quote' AND table_name = 'quotes' AND column_name = 'price_stale'
                """);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getInt(1) == 1;
        }
    }

    private static boolean readPriceStale(Connection connection, String quoteNumber) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT price_stale FROM quote.quotes WHERE quote_number = ?")) {
            ps.setString(1, quoteNumber);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getBoolean(1);
            }
        }
    }

    private static Flyway migrations(String target) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas("quote")
                .defaultSchema("quote")
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(target))
                .load();
    }

    private static Path rollbackScript() {
        Path fromModule = Path.of("src/main/resources/db/rollback/V1_30__drop_quote_price_stale.sql");
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        Path fromRoot = Path.of("backend/services/quote-service/src/main/resources/db/rollback/V1_30__drop_quote_price_stale.sql");
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("V1_30 rollback script not found from " + Path.of("").toAbsolutePath());
    }
}
