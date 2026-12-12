package com.opencrm.contract.commitment;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static com.opencrm.contract.commitment.MinimumSpendServiceTest.*;
import static com.opencrm.contract.commitment.MinimumSpendTest.*;
import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
class CommitmentLedgerIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void concurrentClosePersistsOneEventAndRejectsReissuedCreditAcrossPeriods() throws Exception {
        var ds = new DriverManagerDataSource(DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        var migration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V1_44_3__minimum_spend.sql"));
        migration.execute(ds);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var jdbc = new JdbcTemplate(ds);
        var service = new MinimumSpendService(new JdbcCommitmentLedger(jdbc), new CommitmentProperties(true));
        var request = input("11200", 1, null);
        Callable<Settlement> close = () -> tx.execute(status -> service.close(TENANT, "actor", request));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = pool.invokeAll(List.of(close, close));
            var original = attempts.getFirst().get();
            assertThat(attempts.getLast().get()).isEqualTo(original);
            assertThat(service.get(TENANT, "A", START, 1)).isEqualTo(original);
            var correction = input("11000", 2, original.id());
            tx.execute(status -> service.close(TENANT, "actor", correction));
        }
        var next = new MinimumSpend.Agreement("A", 5, START.plusYears(1), END.plusYears(1), "USD",
                TERMS.rounding(), TERMS.minimum(), TERMS.billing(), TERMS.carry(), TERMS.eligibleSkus(), List.of());
        var reuse = new ClosePeriod(next, 1, null, List.of(), request.newCredits());
        assertThatThrownBy(() -> tx.execute(status -> service.close(TENANT, "actor", reuse)))
                .isInstanceOf(com.opencrm.common.exception.BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commitment_settlements", Integer.class)).isEqualTo(2);
        new ResourceDatabasePopulator(new ClassPathResource("db/rollback/V1_44_3__revert_minimum_spend.sql"))
                .execute(ds);
        migration.execute(ds);
    }
}
