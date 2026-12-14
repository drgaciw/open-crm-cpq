package com.opencrm.pricing.allocation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import org.flywaydb.core.Flyway;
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
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@Tag("integration")
@Testcontainers
class DealAllocationLedgerIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void t27_oneActivePerTenantQuoteAndOneConcurrentReversal_thenRollbackAndRemigrate() throws Exception {
        var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var flyway = Flyway.configure().dataSource(ds).schemas("pricing").defaultSchema("pricing")
                .locations("classpath:db/migration").target("24.7").load();
        flyway.migrate();
        var sql = new ClassPathResource("db/rollback/V24_7__drop_deal_allocations.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);

        var jdbc = new JdbcTemplate(ds);
        var ledger = new JdbcDealAllocationLedger(jdbc, new ObjectMapper().findAndRegisterModules());
        var plan = proposal("a");
        ledger.insert("T", "desk", plan);
        assertThatThrownBy(() -> ledger.insert("T", "desk", proposal("b"))).isInstanceOf(BusinessException.class);
        assertThat(ledger.consume("other", "desk", plan.digest())).isEmpty();
        ledger.insert("other", "desk", proposal("b"));
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var futures = List.of("one", "two").stream().map(actor -> workers.submit(() -> {
                start.await();
                return ledger.consume("T", actor, plan.digest());
            })).toList();
            start.countDown();
            var first = futures.getFirst().get(10, TimeUnit.SECONDS);
            var second = futures.getLast().get(10, TimeUnit.SECONDS);
            assertThat(List.of(first, second)).containsExactlyInAnyOrder(java.util.Optional.of(plan.accepted()),
                    java.util.Optional.empty());
        }
        assertThatThrownBy(() -> ledger.insert("T", "desk", plan)).isInstanceOf(BusinessException.class);
        ledger.insert("T", "desk", proposal("b"));

        try (var connection = ds.getConnection(); var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute(sql))
                    .isInstanceOf(SQLException.class).hasMessageContaining("deal_allocations is not empty");
        }
        flyway.validate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pricing.deal_allocations", Long.class)).isEqualTo(3L);
    }

    private static DealAllocation proposal(String id) {
        var amount = new BigDecimal("3.34");
        var share = new DealAllocation.Share("A", LocalDate.of(2026, 1, 1), amount, new BigDecimal("96.66"),
                null, null, List.of(), null);
        return new DealAllocation("Q", "v1", "USD", id.repeat(64), DealAllocation.Status.PROPOSED,
                amount, BigDecimal.TEN, BigDecimal.ZERO, List.of(), List.of(share));
    }
}
