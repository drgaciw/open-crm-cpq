package com.opencrm.order.fulfillment;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Direction;
import com.opencrm.order.fulfillment.FulfillmentStepLogEntry.Outcome;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-466 Fulfillment Orchestrator PostgreSQL 16 integration tests")
class FulfillmentOrchestratorIntegrationTest {

    private static final Path ROLLBACK_V1_1 = Path.of("src/main/resources/db/rollback/V1_1__drop_orders_schema.sql");
    private static final Path ROLLBACK_V1_2 = Path.of("src/main/resources/db/rollback/V1_2__drop_saga_tables.sql");
    private static final Path ROLLBACK_V1_3 = Path.of("src/main/resources/db/rollback/V1_3__drop_order_tables.sql");
    private static final Path ROLLBACK_V1_4 = Path.of("src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql");
    private static final Path ROLLBACK_V1_5 = Path.of("src/main/resources/db/rollback/V1_5__revert_audit_entries.sql");
    private static final Path ROLLBACK_V1_6 = Path.of("src/main/resources/db/rollback/V1_6__drop_fulfillment_orchestrator.sql");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private FulfillmentRepository fulfillmentRepository;
    @Autowired
    private FulfillmentOrchestratorService orchestrator;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("V1_6 migrate -> non-CASCADE rollback -> re-migrate pinned to .target('1.6') + full chain rollback")
    void v16MigrateRollbackRemigrateAndFullChainRollback() throws Exception {
        String rollbackV16Sql = Files.readString(ROLLBACK_V1_6);
        String executableRollbackSql = rollbackV16Sql.lines()
                .filter(line -> !line.stripLeading().startsWith("--"))
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(executableRollbackSql.toUpperCase()).doesNotContain("CASCADE");

        try (var isolated = new PostgreSQLContainer<>("postgres:16-alpine")) {
            isolated.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.6")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(6);
            flyway.validate();
            assertThat(Arrays.stream(flyway.info().applied())
                    .filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion()))
                    .containsExactly("1.1", "1.2", "1.3", "1.4", "1.5", "1.6");
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var connection = DriverManager.getConnection(
                    isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).contains("fulfillment_requests", "fulfillment_step_log");
                assertThat(hasColumn(statement, "order_lines", "pnr_crossed_at")).isTrue();
                assertThat(hasColumn(statement, "order_lines", "pnr_step")).isTrue();

                // Non-CASCADE V1_6 rollback reverts cleanly to V1_5
                statement.execute(rollbackV16Sql);
                assertThat(tables(statement)).doesNotContain("fulfillment_requests", "fulfillment_step_log");
                assertThat(hasColumn(statement, "order_lines", "pnr_crossed_at")).isFalse();
                assertThat(hasColumn(statement, "order_lines", "pnr_step")).isFalse();
                assertThat(tables(statement)).contains("orders", "order_lines", "audit_entries");

                // Re-migrate pinned to dot-notation 1.6 cleanly recreates V1_6
                Flyway remigrate = Flyway.configure()
                        .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.6")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(tables(statement)).contains("fulfillment_requests", "fulfillment_step_log");
                assertThat(hasColumn(statement, "order_lines", "pnr_crossed_at")).isTrue();
                assertThat(hasColumn(statement, "order_lines", "pnr_step")).isTrue();

                // Full chain rollback V1_6 -> V1_5 -> V1_4 -> V1_3 -> V1_2 -> V1_1 without CASCADE
                statement.execute(rollbackV16Sql);
                statement.execute(Files.readString(ROLLBACK_V1_5));
                statement.execute(Files.readString(ROLLBACK_V1_4));
                statement.execute(Files.readString(ROLLBACK_V1_3));
                statement.execute(Files.readString(ROLLBACK_V1_2));
                statement.execute(Files.readString(ROLLBACK_V1_1));
                var rs = statement.executeQuery(
                        "select count(*) from information_schema.schemata where schema_name = 'orders'");
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    @DisplayName("PostgreSQL 16 JDBC round-trip: happy path PNR stamp on order_lines, pre-PNR compensation, post-PNR NEEDS_ATTENTION, optimistic lock & tenant isolation")
    void endToEndJdbcFulfillmentOrchestrationOnPostgres16() {
        String tenant = "tenant-pg16-466";
        UUID orderId = UUID.randomUUID();
        UUID lineHappyId = UUID.randomUUID();
        UUID lineCompId = UUID.randomUUID();
        UUID lineParkId = UUID.randomUUID();
        Instant now = Instant.now();

        Order order = new Order(
                orderId, tenant, OrderSourceType.QUOTE, "quote-466-" + orderId, 0,
                "cust-466", "USD", new BigDecimal("3000.00"), OrderState.IN_FULFILLMENT,
                null, null, 0L, now, now, null, null);
        assertThat(orderRepository.insertIfAbsent(order)).isTrue();
        orderRepository.insertLines(List.of(
                new OrderLine(lineHappyId, orderId, tenant, 1, "ql-1", "SKU-A", "Enterprise License", 1,
                        new BigDecimal("1000.00"), new BigDecimal("1000.00"), OrderLineState.PENDING, 0L, now, now),
                new OrderLine(lineCompId, orderId, tenant, 2, "ql-2", "SKU-B", "Addon Module", 1,
                        new BigDecimal("1000.00"), new BigDecimal("1000.00"), OrderLineState.PENDING, 0L, now, now),
                new OrderLine(lineParkId, orderId, tenant, 3, "ql-3", "SKU-C", "Cloud Activation", 1,
                        new BigDecimal("1000.00"), new BigDecimal("1000.00"), OrderLineState.PENDING, 0L, now, now)
        ));

        // 1. Happy path -> PNR stamped on BOTH orders.fulfillment_requests and orders.order_lines -> DELIVERED
        FulfillmentRequest happy = orchestrator.startLineFulfillment(tenant, orderId, lineHappyId);
        assertThat(orchestrator.startLineFulfillment(tenant, orderId, lineHappyId).id()).isEqualTo(happy.id());
        orchestrator.handleStepSuccess(tenant, happy.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "reserved");
        FulfillmentRequest atPivot = orchestrator.handleStepSuccess(
                tenant, happy.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, "provisioned");
        assertThat(atPivot.pnrCrossedAt()).isNotNull();

        Map<String, Object> lineHappyRow = jdbc.queryForMap(
                "SELECT state, pnr_crossed_at, pnr_step FROM orders.order_lines WHERE id = ?", lineHappyId);
        assertThat(lineHappyRow.get("pnr_crossed_at")).isNotNull();
        assertThat(lineHappyRow.get("pnr_step")).isEqualTo("DISPATCH_ACTIVATION");

        orchestrator.handleStepSuccess(tenant, happy.id(), FulfillmentStep.DISPATCH_ACTIVATION, "activated");
        FulfillmentRequest delivered = orchestrator.handleStepSuccess(
                tenant, happy.id(), FulfillmentStep.CONFIRM_DELIVERY, "confirmed");
        assertThat(delivered.lineState()).isEqualTo(FulfillmentSagaState.DELIVERED);
        assertThat(jdbc.queryForObject("SELECT state FROM orders.order_lines WHERE id = ?", String.class, lineHappyId))
                .isEqualTo("DELIVERED");

        // 2. Pre-PNR failure at PROVISION_TENANT_RESOURCE -> reverse-order compensation -> COMPENSATED & CANCELLED
        FulfillmentRequest comp = orchestrator.startLineFulfillment(tenant, orderId, lineCompId);
        orchestrator.handleStepSuccess(tenant, comp.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "reserved");
        FulfillmentRequest compensating = orchestrator.handleStepFailure(
                tenant, comp.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, false, "tenant capacity full");
        assertThat(compensating.lineState()).isEqualTo(FulfillmentSagaState.COMPENSATING);
        assertThat(compensating.currentStep()).isEqualTo(FulfillmentStep.RESERVE_ENTITLEMENT);

        FulfillmentRequest compensated = orchestrator.handleCompensationResult(
                tenant, comp.id(), FulfillmentStep.RESERVE_ENTITLEMENT, true, "released cleanly");
        assertThat(compensated.lineState()).isEqualTo(FulfillmentSagaState.COMPENSATED);
        assertThat(jdbc.queryForObject("SELECT state FROM orders.order_lines WHERE id = ?", String.class, lineCompId))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT pnr_crossed_at FROM orders.order_lines WHERE id = ?", Object.class, lineCompId))
                .isNull();
        assertThat(orchestrator.getStepLog(tenant, comp.id()))
                .anyMatch(e -> e.step() == FulfillmentStep.RESERVE_ENTITLEMENT
                        && e.direction() == Direction.COMPENSATION
                        && e.outcome() == Outcome.COMPENSATED);

        // 3. Post-PNR failure at CONFIRM_DELIVERY -> parks in NEEDS_ATTENTION with ZERO compensation entries
        FulfillmentRequest park = orchestrator.startLineFulfillment(tenant, orderId, lineParkId);
        orchestrator.handleStepSuccess(tenant, park.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "reserved");
        orchestrator.handleStepSuccess(tenant, park.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, "provisioned");
        orchestrator.handleStepSuccess(tenant, park.id(), FulfillmentStep.DISPATCH_ACTIVATION, "activated");
        FulfillmentRequest parked = orchestrator.handleStepFailure(
                tenant, park.id(), FulfillmentStep.CONFIRM_DELIVERY, true, "downstream ack timeout");
        assertThat(parked.lineState()).isEqualTo(FulfillmentSagaState.NEEDS_ATTENTION);
        assertThat(parked.pnrCrossedAt()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT state FROM orders.order_lines WHERE id = ?", String.class, lineParkId))
                .isEqualTo("FAILED");
        assertThat(orchestrator.getStepLog(tenant, park.id()))
                .noneMatch(e -> e.direction() == Direction.COMPENSATION);

        // 4. Optimistic locking & cross-tenant isolation enforced on live PG16
        assertThatThrownBy(() -> fulfillmentRepository.updateWithOptimisticLock(parked, 0L))
                .isInstanceOf(FulfillmentOptimisticLockException.class);
        assertThatThrownBy(() -> orchestrator.getRequest("other-tenant", park.id()))
                .isInstanceOf(FulfillmentTenantMismatchException.class);
    }

    private static boolean hasColumn(Statement statement, String tableName, String columnName) throws Exception {
        var rs = statement.executeQuery(
                "select count(*) from information_schema.columns where table_schema = 'orders' "
                        + "and table_name = '" + tableName + "' and column_name = '" + columnName + "'");
        rs.next();
        return rs.getInt(1) == 1;
    }

    private static List<String> tables(Statement statement) throws Exception {
        var rs = statement.executeQuery(
                "select table_name from information_schema.tables where table_schema = 'orders' order by 1");
        List<String> names = new ArrayList<>();
        while (rs.next()) {
            names.add(rs.getString(1));
        }
        return names;
    }
}
