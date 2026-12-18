package com.opencrm.contract.usage.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEC-049 / DEC-050 PostgreSQL 16 integration test for CAM {@code V1_46} + {@code db/rollback/R1_46}.
 *
 * <p>Proves:
 * <ol>
 *   <li>A 17-integer-digit legacy row ({@code 99999999999999999.99}) in {@code rated_usage_periods.rated_amount}
 *       migrates cleanly from {@code numeric(19, 2)} to {@code numeric(21, 4)} with zero overflow and lossless replay.</li>
 *   <li>Manual rollback {@code R1_46} fails closed via its {@code DO $$} guard when a lossy {@code v2}
 *       {@code KWD 12.346} row exists.</li>
 *   <li>Once cleared, {@code R1_46} rolls back cleanly (zero {@code CASCADE}) and {@code .target("1.46")}
 *       re-migrates cleanly.</li>
 * </ol></p>
 */
@Tag("integration")
@Tag("docker")
@Testcontainers
@DisplayName("W66.1 (DEC-049/DEC-050): CAM V1_46 numeric(21,4) legacy 17-digit, lossy-rollback guard & remigrate IT")
class UsageRatingRoundingV146MigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    @Test
    @DisplayName("V1_46 preserves 17-integer-digit legacy rated_amount, blocks lossy KWD 12.346 rollback, and cleanly rolls back & remigrates")
    void migratesLegacy17IntegerDigitsGuardsLossyRollbackAndRemigrates() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl() + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=contract",
                POSTGRES.getUsername(),
                POSTGRES.getPassword());

        // 1. Migrate to V1_45 and insert a 17-integer-digit legacy numeric(19,2) rated_amount row
        flyway(ds, "1.45").migrate();
        JdbcTemplate jdbc = new JdbcTemplate(ds);

        UUID tenantId = UUID.fromString("11111111-1111-4111-8111-111111111146");
        UUID legacyId = UUID.fromString("22222222-2222-4222-8222-222222222146");
        String digest = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

        jdbc.update("""
                INSERT INTO rated_usage_periods
                    (id, tenant_id, subscription_id, contract_id, metric_code, billing_period_start, billing_period_end,
                     total_quantity, included_record_count, excluded_late_count, rated_amount, effective_unit_rate,
                     currency_code, tier_model, rate_schedule_uuid, rate_schedule_version, frozen, trace_digest,
                     rated_at, rated_by, version)
                VALUES (?, ?, 'SUB-LEGACY', 'CTR-LEGACY', 'API_CALL', DATE '2026-06-01', DATE '2026-06-30',
                        1.0000, 1, 0, 99999999999999999.99, 1.0000,
                        'USD', 'STAIRSTEP', 'sched-legacy', 1, true, ?, NOW(), 'oid-it', 0)
                """, legacyId, tenantId, digest);

        // 2. Migrate cleanly to V1_46 -> numeric(21,4) preserves all 17 integer digits with zero overflow
        flyway(ds, "1.46").migrate();
        BigDecimal migratedAmount = jdbc.queryForObject(
                "SELECT rated_amount FROM rated_usage_periods WHERE id = ?", BigDecimal.class, legacyId);
        assertThat(migratedAmount).isEqualByComparingTo("99999999999999999.9900");
        String legacyVersion = jdbc.queryForObject(
                "SELECT rounding_policy_version FROM rated_usage_periods WHERE id = ?", String.class, legacyId);
        assertThat(legacyVersion).isEqualTo("v1");

        // 3. Insert a v2 KWD row with 3-decimal rated_amount = 12.346
        UUID kwdId = UUID.fromString("33333333-3333-4333-8333-333333333146");
        jdbc.update("""
                INSERT INTO rated_usage_periods
                    (id, tenant_id, subscription_id, contract_id, metric_code, billing_period_start, billing_period_end,
                     total_quantity, included_record_count, excluded_late_count, rated_amount, effective_unit_rate,
                     currency_code, tier_model, rate_schedule_uuid, rate_schedule_version, rounding_policy_version,
                     frozen, trace_digest, rated_at, rated_by, version)
                VALUES (?, ?, 'SUB-KWD', 'CTR-KWD', 'API_CALL', DATE '2026-06-01', DATE '2026-06-30',
                        1.0000, 1, 0, 12.3460, 12.3460,
                        'KWD', 'GRADUATED', 'sched-kwd', 1, 'v2', true, ?, NOW(), 'oid-it', 0)
                """, kwdId, tenantId, digest);

        String rollbackSql = new ClassPathResource("db/rollback/R1_46__drop_usage_rating_rounding_version_and_scale.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        assertThat(rollbackSql.toUpperCase()).doesNotContain("CASCADE");

        // 4. Rollback MUST fail closed with SQLSTATE P0001 while non-v1 row exists (and mutate nothing)
        assertThatThrownBy(() -> executeScript(ds, rollbackSql))
                .isInstanceOfSatisfying(SQLException.class, ex -> {
                    assertThat(ex.getSQLState()).isEqualTo("P0001");
                    assertThat(ex.getMessage()).contains("non-v1 rounding_policy_version");
                });
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.46'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT rated_amount FROM rated_usage_periods WHERE id = ?", BigDecimal.class, kwdId))
                .isEqualByComparingTo("12.3460");

        // 5. Remove v2 row and insert a separate v1 row with 3-decimal rated_amount = 12.3460 to independently
        //    exercise the fractional-precision guard (SQLSTATE P0001) and verify zero mutation after rejection
        jdbc.update("DELETE FROM rated_usage_periods WHERE id = ?", kwdId);

        UUID v1FractionalId = UUID.fromString("44444444-4444-4444-8444-444444444146");
        jdbc.update("""
                INSERT INTO rated_usage_periods
                    (id, tenant_id, subscription_id, contract_id, metric_code, billing_period_start, billing_period_end,
                     total_quantity, included_record_count, excluded_late_count, rated_amount, effective_unit_rate,
                     currency_code, tier_model, rate_schedule_uuid, rate_schedule_version, rounding_policy_version,
                     frozen, trace_digest, rated_at, rated_by, version)
                VALUES (?, ?, 'SUB-FRAC', 'CTR-FRAC', 'API_CALL', DATE '2026-06-01', DATE '2026-06-30',
                        1.0000, 1, 0, 12.3460, 12.3460,
                        'USD', 'GRADUATED', 'sched-frac', 1, 'v1', true, ?, NOW(), 'oid-it', 0)
                """, v1FractionalId, tenantId, digest);

        assertThatThrownBy(() -> executeScript(ds, rollbackSql))
                .isInstanceOfSatisfying(SQLException.class, ex -> {
                    assertThat(ex.getSQLState()).isEqualTo("P0001");
                    assertThat(ex.getMessage()).contains("fractional precision beyond scale 2");
                });
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.46'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT rated_amount FROM rated_usage_periods WHERE id = ?", BigDecimal.class, v1FractionalId))
                .isEqualByComparingTo("12.3460");

        // 6. Clear the v1 fractional row; rollback now succeeds cleanly and re-migrate to .target("1.46") passes
        jdbc.update("DELETE FROM rated_usage_periods WHERE id = ?", v1FractionalId);
        executeScript(ds, rollbackSql);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.46'", Integer.class))
                .isZero();
        BigDecimal rolledBackLegacy = jdbc.queryForObject(
                "SELECT rated_amount FROM rated_usage_periods WHERE id = ?", BigDecimal.class, legacyId);
        assertThat(rolledBackLegacy).isEqualByComparingTo("99999999999999999.99");

        flyway(ds, "1.46").migrate();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1.46' AND success = true",
                Integer.class))
                .isEqualTo(1);
    }

    private static Flyway flyway(DriverManagerDataSource ds, String target) {
        return Flyway.configure()
                .dataSource(ds)
                .schemas("contract")
                .defaultSchema("contract")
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
