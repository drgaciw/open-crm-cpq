package com.opencrm.pricing.guidance;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DRG-438: V14 constraints on guidance_bands, exercised against real PostgreSQL. */
@Tag("integration")
@Testcontainers
class GuidanceBandExclusionIntegrationTest {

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

    private void insert(String segment, String product, String volFrom, String volTo,
                        String effFrom, String effTo, String floor, String target, String ceiling) {
        jdbc.update("""
                INSERT INTO pricing.guidance_bands
                    (uuid, segment, product_external_id, volume_from, volume_to,
                     floor_pct, target_pct, ceiling_pct, effective_from, effective_to, band_set_version)
                VALUES (?, ?, ?, ?::numeric, ?::numeric, ?::numeric, ?::numeric, ?::numeric,
                        ?::date, ?::date, 'v1')
                """,
                UUID.randomUUID().toString(), segment, product, volFrom, volTo,
                floor, target, ceiling, effFrom, effTo);
    }

    private void insertDefault(String segment, String product, String volFrom, String volTo,
                               String effFrom, String effTo) {
        insert(segment, product, volFrom, volTo, effFrom, effTo, "0.1", "0.2", "0.3");
    }

    private static String cause(Throwable ex) {
        Throwable c = ex;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getMessage() == null ? "" : c.getMessage();
    }

    @Test
    void overlappingVolumeAndWindowInSameScopeIsRejected() {
        insertDefault("ENTERPRISE", "SKU-1", "0", "100", "2026-01-01", "2026-06-30");
        assertThatThrownBy(() -> insertDefault("ENTERPRISE", "SKU-1", "50", "200", "2026-06-30", null))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_no_overlap"));
    }

    @Test
    void overlappingSegmentWideBandsAreRejectedEvenThoughProductIsNull() {
        insertDefault("SMB", null, "0", null, "2026-01-01", null);
        assertThatThrownBy(() -> insertDefault("SMB", null, "10", "20", "2027-01-01", null))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_no_overlap"));
    }

    @Test
    void adjacentVolumeRangesAndAdjacentWindowsAreAllowed() {
        insertDefault("ENTERPRISE", "SKU-1", "0", "100", "2026-01-01", "2026-06-30");
        insertDefault("ENTERPRISE", "SKU-1", "100", null, "2026-01-01", "2026-06-30"); // volume_to exclusive
        insertDefault("ENTERPRISE", "SKU-1", "0", "100", "2026-07-01", null);          // day after effective_to
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM pricing.guidance_bands", Integer.class);
        assertThat(count).isEqualTo(3);
    }

    @Test
    void productSpecificAndSegmentWideBandsMayCoexistAndOtherSegmentsAreIndependent() {
        insertDefault("ENTERPRISE", null, "0", null, "2026-01-01", null);
        insertDefault("ENTERPRISE", "SKU-1", "0", null, "2026-01-01", null);
        insertDefault("SMB", null, "0", null, "2026-01-01", null);
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM pricing.guidance_bands", Integer.class);
        assertThat(count).isEqualTo(3);
    }

    @Test
    void softDeletedBandsDoNotBlockReplacement() {
        insertDefault("ENTERPRISE", "SKU-1", "0", null, "2026-01-01", null);
        jdbc.update("UPDATE pricing.guidance_bands SET is_deleted = true");
        insertDefault("ENTERPRISE", "SKU-1", "0", null, "2026-01-01", null);
        Integer live = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.guidance_bands WHERE is_deleted = false", Integer.class);
        assertThat(live).isEqualTo(1);
    }

    @Test
    void floorTargetCeilingOrderingAndRangeAreEnforcedByCheckConstraints() {
        assertThatThrownBy(() -> insert("SMB", null, "0", null, "2026-01-01", null, "0.3", "0.2", "0.4"))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_pct_order"));
        assertThatThrownBy(() -> insert("SMB", null, "0", null, "2026-01-01", null, "0.1", "0.5", "0.4"))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_pct_order"));
        assertThatThrownBy(() -> insert("SMB", null, "0", null, "2026-01-01", null, "0.1", "0.2", "1.5"))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_pct_range"));
        assertThatThrownBy(() -> insert("SMB", null, "0", null, "2026-01-01", null, "-0.1", "0.2", "0.3"))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_pct_range"));
        // equal values are allowed
        insert("SMB", null, "0", null, "2026-01-01", null, "0.2", "0.2", "0.2");
    }

    @Test
    void emptyVolumeRangeAndInvertedWindowAreRejected() {
        assertThatThrownBy(() -> insertDefault("SMB", null, "10", "10", "2026-01-01", null))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_volume_range"));
        assertThatThrownBy(() -> insertDefault("SMB", null, "0", null, "2026-02-01", "2026-01-01"))
                .satisfies(ex -> assertThat(cause(ex)).contains("guidance_bands_effective_window"));
    }
}
