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
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-996 (A3 + A7) PostgreSQL 16 integration proof for {@code V1_31__quote_commercial_digest_and_price_guarantee.sql}
 * and its manual non-CASCADE rollback {@code db/rollback/V1_31__drop_quote_commercial_digest_and_price_guarantee.sql}.
 */
@Tag("integration")
@Testcontainers
@DisplayName("DRG-996 V1_31 commercial_dependency_digest & price_guarantee_end_date migration and non-CASCADE rollback")
class QuoteCommercialDigestMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(384L * 1024 * 1024));
    }

    @Test
    void v131MigratesPersistsDigestAndPriceGuaranteeRollsBackWithoutCascadeAndRemigrates() throws Exception {
        migrations("1.31").migrate();

        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            assertThat(hasColumn(connection, "commercial_dependency_digest")).isTrue();
            assertThat(hasColumn(connection, "price_guarantee_end_date")).isTrue();

            String uuid = UUID.randomUUID().toString();
            String quoteNumber = "Q-V131-" + uuid.substring(0, 8);
            String digest = "a".repeat(64);
            LocalDate validUntil = LocalDate.of(2026, 7, 31);
            LocalDate priceGuaranteeEnd = LocalDate.of(2026, 7, 15);

            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO quote.quotes (
                        uuid, quote_number, name, customer_external_id, status, deal_type,
                        valid_until, commercial_dependency_digest, price_guarantee_end_date
                    )
                    VALUES (?, ?, 'V131 Quote', 'cust-1', 'DRAFT', 'NEW', ?, ?, ?)
                    """)) {
                insert.setString(1, uuid);
                insert.setString(2, quoteNumber);
                insert.setDate(3, Date.valueOf(validUntil));
                insert.setString(4, digest);
                insert.setDate(5, Date.valueOf(priceGuaranteeEnd));
                assertThat(insert.executeUpdate()).isEqualTo(1);
            }

            try (PreparedStatement query = connection.prepareStatement("""
                    SELECT valid_until, commercial_dependency_digest, price_guarantee_end_date
                    FROM quote.quotes WHERE quote_number = ?
                    """)) {
                query.setString(1, quoteNumber);
                try (ResultSet rs = query.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getDate(1).toLocalDate()).isEqualTo(validUntil);
                    assertThat(rs.getString(2)).isEqualTo(digest);
                    assertThat(rs.getDate(3).toLocalDate()).isEqualTo(priceGuaranteeEnd);
                }
            }

            // Execute manual non-CASCADE rollback script
            String rollbackSql = Files.readString(rollbackScript());
            assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");
            try (Statement st = connection.createStatement()) {
                st.execute(rollbackSql);
            }

            assertThat(hasColumn(connection, "commercial_dependency_digest")).isFalse();
            assertThat(hasColumn(connection, "price_guarantee_end_date")).isFalse();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.31'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }

            // Re-migrate cleanly to dot-notation 1.31
            migrations("1.31").migrate();
            assertThat(hasColumn(connection, "commercial_dependency_digest")).isTrue();
            assertThat(hasColumn(connection, "price_guarantee_end_date")).isTrue();
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT count(*) FROM quote.flyway_schema_history WHERE version = '1.31' AND success = true")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
    }

    private static boolean hasColumn(Connection connection, String columnName) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT count(*) FROM information_schema.columns
                WHERE table_schema = 'quote' AND table_name = 'quotes' AND column_name = ?
                """)) {
            ps.setString(1, columnName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) == 1;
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
        Path fromModule = Path.of("src/main/resources/db/rollback/V1_31__drop_quote_commercial_digest_and_price_guarantee.sql");
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        Path fromRoot = Path.of("backend/services/quote-service/src/main/resources/db/rollback/V1_31__drop_quote_commercial_digest_and_price_guarantee.sql");
        if (Files.isRegularFile(fromRoot)) {
            return fromRoot;
        }
        throw new IllegalStateException("V1_31 rollback script not found from " + Path.of("").toAbsolutePath());
    }
}
