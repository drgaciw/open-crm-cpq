package com.opencrm.pricing.ratetier;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEC-049 / DEC-050 PostgreSQL 16 integration test for pricing-service {@code V27} + {@code db/rollback/R27}.
 *
 * <p>Proves:
 * <ol>
 *   <li>A 17-integer-digit legacy row ({@code 99999999999999999.99}) migrates cleanly from {@code NUMERIC(19, 2)}
 *       to {@code NUMERIC(21, 4)} with zero overflow and lossless replay.</li>
 *   <li>Manual rollback {@code R27} fails closed via its {@code DO $$} guard when a lossy {@code v2}
 *       {@code KWD 12.346} row exists.</li>
 *   <li>Once cleared, {@code R27} rolls back cleanly (zero {@code CASCADE}) and {@code .target("27")}
 *       re-migrates cleanly.</li>
 * </ol></p>
 */
@Tag("integration")
@Tag("docker")
@Testcontainers
@DisplayName("W66.1 (DEC-049/DEC-050): pricing-service V27 numeric(21,4) legacy 17-digit, lossy-rollback guard & remigrate IT")
class RateTierRoundingV27MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    @Test
    @DisplayName("V27 preserves 17-integer-digit legacy flat_fee, blocks lossy KWD 12.346 rollback, and cleanly rolls back & remigrates")
    void migratesLegacy17IntegerDigitsGuardsLossyRollbackAndRemigrates() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        // 1. Migrate to V26 and insert a 17-integer-digit legacy NUMERIC(19,2) flat_fee row
        flyway(ds, "26").migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        Long legacyScheduleId = jdbc.queryForObject("""
                INSERT INTO pricing.rate_tier_schedules
                    (uuid, tenant_id, product_external_id, metric_code, currency_code, tier_model,
                     valid_from, schedule_version, is_deleted)
                VALUES ('00000000-0000-4000-8000-000000000027', 'tenant-v27', 'PROD-LEGACY', 'API_CALL', 'USD',
                        'STAIRSTEP', DATE '2026-01-01', 1, false)
                RETURNING id
                """, Long.class);
        jdbc.update("""
                INSERT INTO pricing.rate_tiers (schedule_id, tier_order, lower_bound, upper_bound, unit_rate, flat_fee)
                VALUES (?, 1, 0.0000, NULL, 0.0000, 99999999999999999.99)
                """, legacyScheduleId);

        // 2. Migrate cleanly to V27 -> NUMERIC(21,4) preserves all 17 integer digits with zero overflow
        flyway(ds, "27").migrate();
        BigDecimal migratedFlatFee = jdbc.queryForObject(
                "SELECT flat_fee FROM pricing.rate_tiers WHERE schedule_id = ?", BigDecimal.class, legacyScheduleId);
        assertThat(migratedFlatFee).isEqualByComparingTo("99999999999999999.9900");
        String legacyVersion = jdbc.queryForObject(
                "SELECT rounding_policy_version FROM pricing.rate_tier_schedules WHERE id = ?",
                String.class, legacyScheduleId);
        assertThat(legacyVersion).isEqualTo("v1");

        // 3. Insert a v2 KWD schedule with 3-decimal flat_fee = 12.346
        Long kwdScheduleId = jdbc.queryForObject("""
                INSERT INTO pricing.rate_tier_schedules
                    (uuid, tenant_id, product_external_id, metric_code, currency_code, tier_model,
                     valid_from, schedule_version, rounding_policy_version, is_deleted)
                VALUES ('00000000-0000-4000-8000-000000000028', 'tenant-v27', 'PROD-KWD', 'API_CALL', 'KWD',
                        'STAIRSTEP', DATE '2026-01-01', 1, 'v2', false)
                RETURNING id
                """, Long.class);
        jdbc.update("""
                INSERT INTO pricing.rate_tiers (schedule_id, tier_order, lower_bound, upper_bound, unit_rate, flat_fee)
                VALUES (?, 1, 0.0000, NULL, 0.0000, 12.3460)
                """, kwdScheduleId);

        String rollbackSql = new ClassPathResource("db/rollback/R27__drop_rate_tier_rounding_policy_version.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        // 4. Rollback MUST fail closed with SQLSTATE P0001 while non-v1 row exists (and mutate nothing)
        assertThatThrownBy(() -> executeScript(ds, rollbackSql))
                .isInstanceOfSatisfying(SQLException.class, ex -> {
                    assertThat(ex.getSQLState()).isEqualTo("P0001");
                    assertThat(ex.getMessage()).contains("non-v1 rounding_policy_version");
                });
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '27'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT flat_fee FROM pricing.rate_tiers WHERE schedule_id = ?", BigDecimal.class, kwdScheduleId))
                .isEqualByComparingTo("12.3460");

        // 5. Remove v2 row and insert a separate v1 row with 3-decimal flat_fee = 12.3460 to independently
        //    exercise the fractional-precision guard (SQLSTATE P0001) and verify zero mutation after rejection
        jdbc.update("DELETE FROM pricing.rate_tiers WHERE schedule_id = ?", kwdScheduleId);
        jdbc.update("DELETE FROM pricing.rate_tier_schedules WHERE id = ?", kwdScheduleId);

        Long v1FractionalScheduleId = jdbc.queryForObject("""
                INSERT INTO pricing.rate_tier_schedules
                    (uuid, tenant_id, product_external_id, metric_code, currency_code, tier_model,
                     valid_from, schedule_version, rounding_policy_version, is_deleted)
                VALUES ('00000000-0000-4000-8000-000000000029', 'tenant-v27', 'PROD-FRAC', 'API_CALL', 'USD',
                        'STAIRSTEP', DATE '2026-01-01', 1, 'v1', false)
                RETURNING id
                """, Long.class);
        jdbc.update("""
                INSERT INTO pricing.rate_tiers (schedule_id, tier_order, lower_bound, upper_bound, unit_rate, flat_fee)
                VALUES (?, 1, 0.0000, NULL, 0.0000, 12.3460)
                """, v1FractionalScheduleId);

        assertThatThrownBy(() -> executeScript(ds, rollbackSql))
                .isInstanceOfSatisfying(SQLException.class, ex -> {
                    assertThat(ex.getSQLState()).isEqualTo("P0001");
                    assertThat(ex.getMessage()).contains("fractional precision beyond scale 2");
                });
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '27'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT flat_fee FROM pricing.rate_tiers WHERE schedule_id = ?", BigDecimal.class, v1FractionalScheduleId))
                .isEqualByComparingTo("12.3460");

        // 6. Clear the v1 fractional row; rollback now succeeds cleanly and re-migrate to .target("27") passes
        jdbc.update("DELETE FROM pricing.rate_tiers WHERE schedule_id = ?", v1FractionalScheduleId);
        jdbc.update("DELETE FROM pricing.rate_tier_schedules WHERE id = ?", v1FractionalScheduleId);
        executeScript(ds, rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '27'", Integer.class))
                .isZero();
        BigDecimal rolledBackLegacy = jdbc.queryForObject(
                "SELECT flat_fee FROM pricing.rate_tiers WHERE schedule_id = ?", BigDecimal.class, legacyScheduleId);
        assertThat(rolledBackLegacy).isEqualByComparingTo("99999999999999999.99");

        flyway(ds, "27").migrate();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '27' AND success = true",
                Integer.class))
                .isEqualTo(1);
    }

    private static Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private static void executeScript(DriverManagerDataSource ds, String sql) throws Exception {
        try (Connection conn = ds.getConnection(); Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }
}
