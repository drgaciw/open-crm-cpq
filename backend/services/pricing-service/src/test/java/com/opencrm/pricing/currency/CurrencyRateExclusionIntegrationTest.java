package com.opencrm.pricing.currency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** DRG-437: V12 gist exclusion rejects overlapping windows for the same pair. */
@Tag("integration")
@Testcontainers
class CurrencyRateExclusionIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    private JdbcTemplate jdbc;

    @BeforeEach
    void migrate() {
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").cleanDisabled(false).load().clean();
        Flyway.configure().dataSource(dataSource).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @Test
    void overlappingWindowForSamePairIsRejected() {
        insert("USD", "EUR", "2026-01-01", "2026-06-30");
        assertThatThrownBy(() -> insert("USD", "EUR", "2026-06-30", null))
                .hasMessageContaining("currency_rates_no_overlapping_range");
    }

    @Test
    void openEndedWindowOverlapsLaterWindow() {
        insert("USD", "EUR", "2026-01-01", null);
        assertThatThrownBy(() -> insert("USD", "EUR", "2030-01-01", "2030-12-31"))
                .hasMessageContaining("currency_rates_no_overlapping_range");
    }

    @Test
    void adjacentWindowsDifferentPairsAndSoftDeletedHistoryAreAllowed() {
        insert("USD", "EUR", "2026-01-01", "2026-06-30");
        insert("USD", "EUR", "2026-07-01", null);
        insert("EUR", "USD", "2026-01-01", null);
        insert("USD", "GBP", "2026-01-01", null);
        jdbc.update("UPDATE pricing.currency_rates SET is_deleted = true WHERE from_currency='USD' AND to_currency='GBP'");
        insert("USD", "GBP", "2026-01-01", null);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pricing.currency_rates", Integer.class)).isEqualTo(5);
    }

    @Test
    void checkConstraintsRejectBadRows() {
        assertThatThrownBy(() -> insert("USD", "USD", "2026-01-01", null)).hasMessageContaining("currency_rates_distinct_pair");
        assertThatThrownBy(() -> insert("USD", "EUR", "2026-02-01", "2026-01-01")).hasMessageContaining("currency_rates_window_order");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pricing.currency_rates (uuid, from_currency, to_currency, rate, effective_from)
                VALUES (?, 'USD', 'EUR', 0, DATE '2026-01-01')""", UUID.randomUUID().toString()))
                .hasMessageContaining("currency_rates_positive_rate");
    }

    private void insert(String from, String to, String start, String end) {
        jdbc.update("""
                INSERT INTO pricing.currency_rates (uuid, from_currency, to_currency, rate, effective_from, effective_to)
                VALUES (?, ?, ?, 1.5, ?::date, ?::date)""", UUID.randomUUID().toString(), from, to, start, end);
    }
}
