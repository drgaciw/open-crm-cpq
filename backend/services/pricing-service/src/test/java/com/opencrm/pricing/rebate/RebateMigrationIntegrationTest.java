package com.opencrm.pricing.rebate;

import com.opencrm.pricing.config.GlobalExceptionHandler;
import com.opencrm.pricing.config.PricingClockConfig;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.currency.CurrencyRoundingProperties;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import com.opencrm.security.web.OpenCrmSecurityAutoConfiguration;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DRG-499 PostgreSQL 16 Testcontainers integration suite:
 * validates Flyway V22 schema, append-only SQLSTATE 42501 triggers on {@code rebate_accruals},
 * and manual non-CASCADE rollback + clean re-migration pinned to {@code .target("22")}.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(
        classes = RebateMigrationIntegrationTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.profiles.active=test",
                "opencrm.security.mode=jwt",
                "opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER,
                "opencrm.kafka.inbox.enabled=false",
                "opencrm.outbox.relay.enabled=false",
                "spring.kafka.listener.auto-startup=false",
                "spring.datasource.driver-class-name=org.postgresql.Driver",
                "spring.datasource.hikari.maximum-pool-size=8",
                "spring.autoconfigure.exclude="
                        + "com.azure.spring.cloud.autoconfigure.implementation.context.AzureTokenCredentialAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.compatibility.AzureCompatibilityVerifierAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.aadb2c.configuration.AadB2cResourceServerAutoConfiguration,"
                        + "com.azure.spring.cloud.autoconfigure.implementation.kafka.AzureEventHubsKafkaOAuth2AutoConfiguration"
        })
@DisplayName("DRG-499 PostgreSQL 16 V22 rebate schema, 42501 append-only triggers, and .target('22') rollback IT")
class RebateMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.withCreateContainerCmdModifier(command -> command.getHostConfig().withMemory(256L * 1024 * 1024));
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=pricing");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @ImportAutoConfiguration(OpenCrmSecurityAutoConfiguration.class)
    @EntityScan(basePackageClasses = {RebateProgram.class, RebateAccrual.class})
    @EnableJpaRepositories(basePackageClasses = {RebateProgramRepository.class, RebateAccrualRepository.class})
    @Import({
            TestJwtDecoderConfiguration.class,
            RebateSecurityConfiguration.class,
            RebateService.class,
            CurrencyRounding.class,
            CurrencyRoundingProperties.class,
            PricingClockConfig.class,
            GlobalExceptionHandler.class
    })
    static class App {
    }

    @Autowired
    private RebateService rebateService;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("rebate_accruals rejects UPDATE, DELETE, and TRUNCATE with SQLSTATE 42501")
    void rebateAccrualsAreAppendOnlyAtDatabaseLayer() {
        RebateDtos.RebateProgramDto program = rebateService.defineProgram(
                "tenant-it", "actor-it", new RebateDtos.DefineRebateProgramRequest(
                        "partner-it", "IT-REB-" + UUID.randomUUID().toString().substring(0, 8),
                        "IT Rebate", "USD", RebateType.PERCENT_OF_NET,
                        new BigDecimal("10.00"), null, LocalDate.of(2026, 1, 1), null,
                        RebateProgramStatus.ACTIVE));

        RebateDtos.RebateAccrualDto accrual = rebateService.accrueRebate(
                "tenant-it", "actor-it", new RebateDtos.AccrueRebateRequest(
                        program.id(), "partner-it", "contract-it-1", "idem-" + UUID.randomUUID(),
                        new BigDecimal("200.00"), "USD", LocalDate.of(2026, 6, 1)));

        assertThat(accrual.accruedAmount()).isEqualByComparingTo("20.00");

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE pricing.rebate_accruals SET accrued_amount = 999 WHERE id = ?", accrual.id()))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        assertThatThrownBy(() -> jdbc.update(
                "DELETE FROM pricing.rebate_accruals WHERE id = ?", accrual.id()))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));

        assertThatThrownBy(() -> jdbc.execute("TRUNCATE TABLE pricing.rebate_accruals"))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(ex -> assertThat(((SQLException) rootCause(ex)).getSQLState()).isEqualTo("42501"));
    }

    @Test
    @DisplayName("V22 migrate -> non-CASCADE rollback -> re-migrate pinned to .target('22')")
    void v22RollbackAndCleanRemigration() throws Exception {
        try (PostgreSQLContainer isolated = new PostgreSQLContainer("postgres:16-alpine")) {
            isolated.withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withMemory(256L * 1024 * 1024));
            isolated.start();
            DriverManagerDataSource ds = new DriverManagerDataSource(
                    isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword());

            Flyway.configure()
                    .dataSource(ds)
                    .schemas("pricing")
                    .defaultSchema("pricing")
                    .locations("classpath:db/migration")
                    .target("22")
                    .load()
                    .migrate();

            String rollbackSql = new ClassPathResource("db/rollback/V22__drop_rebate_programs_and_accruals.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
                stmt.execute(rollbackSql);
            }

            JdbcTemplate isolatedJdbc = new JdbcTemplate(ds);
            Integer historyAfterRollback = isolatedJdbc.queryForObject(
                    "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '22'", Integer.class);
            assertThat(historyAfterRollback).isZero();

            Flyway.configure()
                    .dataSource(ds)
                    .schemas("pricing")
                    .defaultSchema("pricing")
                    .locations("classpath:db/migration")
                    .target("22")
                    .load()
                    .migrate();

            Integer historyAfterRemigrate = isolatedJdbc.queryForObject(
                    "SELECT COUNT(*) FROM pricing.flyway_schema_history WHERE version = '22' AND success = true",
                    Integer.class);
            assertThat(historyAfterRemigrate).isEqualTo(1);
        }
    }

    private static Throwable rootCause(Throwable t) {
        Throwable curr = t;
        while (curr.getCause() != null) {
            curr = curr.getCause();
        }
        return curr;
    }
}
