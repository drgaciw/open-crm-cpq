package com.opencrm.pricing.ramp.migration;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger.CreditConsumptionClaim;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger.CreditConsumptionRecord;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DEC-048 L6-R04 / L6-R12 PostgreSQL 16 integration test proving {@link JdbcMigrationCreditConsumptionLedger}
 * against Flyway V23 {@code pricing.migration_credit_consumptions} ({@code UNIQUE (tenant_id, credit_ref)}).
 */
@Tag("integration")
@Tag("docker")
@Testcontainers
@DisplayName("DRG-573/1026 PostgreSQL 16 V23 migration_credit_consumptions uniqueness & cross-channel ledger IT")
class MigrationCreditConsumptionLedgerIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withMemory(256L * 1024 * 1024)
                    .withMemorySwap(256L * 1024 * 1024)
                    .withNanoCPUs(1_000_000_000L));

    @Test
    @DisplayName("V23 pricing.migration_credit_consumptions enforces single consumption across immediate conversion & phased hybrid migration with tenant isolation")
    void enforcesSingleConsumptionAcrossChannelsAndTenantIsolation() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

        Flyway.configure()
                .dataSource(ds)
                .schemas("pricing")
                .defaultSchema("pricing")
                .locations("classpath:db/migration")
                .target("23")
                .load()
                .migrate();

        JdbcTemplate jdbc = new JdbcTemplate(ds);
        JdbcMigrationCreditConsumptionLedger ledger = new JdbcMigrationCreditConsumptionLedger(jdbc);

        // 1. Immediate conversion consumes CRED-PREPAID-5000 for tenant-a
        CreditConsumptionRecord first = ledger.consumeOnce(new CreditConsumptionClaim(
                "tenant-a", "CRED-PREPAID-5000", "CTR-ONPREM-1", "CTR-SAAS-1",
                new BigDecimal("5000.00"), "USD",
                MigrationCreditConsumptionLedger.CHANNEL_IMMEDIATE_CONVERSION, "user:ops-1"));
        assertThat(first.id()).isNotNull();
        assertThat(ledger.isConsumed("tenant-a", "CRED-PREPAID-5000")).isTrue();

        // 2. Phased hybrid retry for same tenant + creditRef fails closed 409 MIGRATION_CREDIT_ALREADY_CONSUMED
        assertThatThrownBy(() -> ledger.consumeOnce(new CreditConsumptionClaim(
                "tenant-a", "CRED-PREPAID-5000", "CTR-ONPREM-1", "CTR-SAAS-2",
                new BigDecimal("5000.00"), "USD",
                MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "user:ops-2")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                    assertThat(ex.getMessage()).contains("CRED-PREPAID-5000").contains("IMMEDIATE_CONVERSION");
                });

        // 3. Different tenant (tenant-b) with same creditRef succeeds independently
        CreditConsumptionRecord tenantB = ledger.consumeOnce(new CreditConsumptionClaim(
                "tenant-b", "CRED-PREPAID-5000", "CTR-B-1", "CTR-B-2",
                new BigDecimal("5000.00"), "USD",
                MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "user:ops-b"));
        assertThat(tenantB.id()).isNotEqualTo(first.id());

        Integer rowCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pricing.migration_credit_consumptions WHERE credit_ref = 'CRED-PREPAID-5000'",
                Integer.class);
        assertThat(rowCount).isEqualTo(2);

        // 4. Inside an explicit PostgreSQL transaction, an atomic conditional insert collision MUST NOT abort
        // the transaction (no SQLSTATE 25P02) so follow-up queries on the same tx succeed cleanly.
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        Integer postCollisionCount = tx.execute(_ -> {
            assertThatThrownBy(() -> ledger.consumeOnce(new CreditConsumptionClaim(
                    "tenant-a", "CRED-PREPAID-5000", "CTR-ONPREM-1", "CTR-SAAS-3",
                    new BigDecimal("5000.00"), "USD",
                    MigrationCreditConsumptionLedger.CHANNEL_PHASED_MIGRATION, "user:ops-3")))
                    .isInstanceOfSatisfying(BusinessException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(ex.getErrorCode()).isEqualTo(MigrationCreditConsumptionLedger.ERR_CREDIT_ALREADY_CONSUMED);
                    });
            return jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pricing.migration_credit_consumptions WHERE tenant_id = 'tenant-a'",
                    Integer.class);
        });
        assertThat(postCollisionCount).isEqualTo(1);
    }
}
