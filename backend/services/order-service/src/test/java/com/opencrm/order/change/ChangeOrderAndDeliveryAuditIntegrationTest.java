package com.opencrm.order.change;

import com.opencrm.order.audit.DeliveryAuditEntry;
import com.opencrm.order.audit.DeliveryAuditService;
import com.opencrm.order.audit.DeliveryAuditService.FulfillmentEvaluationResult;
import com.opencrm.order.audit.DeliveryMilestone;
import com.opencrm.order.change.ChangeOrderRepository.OrderHeaderRecord;
import com.opencrm.order.change.ChangeOrderService.ChangeOrderLineInput;
import com.opencrm.order.change.ChangeOrderService.CreateChangeOrderRequest;
import com.opencrm.order.change.ChangeOrderService.InFlightLineRevisionRequest;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.fulfillment.FulfillmentOrchestratorService;
import com.opencrm.order.fulfillment.FulfillmentRequest;
import com.opencrm.order.fulfillment.FulfillmentStep;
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
import org.testcontainers.postgresql.PostgreSQLContainer;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-467 & DRG-468 Change Orders & Delivery Audit PostgreSQL 16 IT")
class ChangeOrderAndDeliveryAuditIntegrationTest {

    private static final Path ROLLBACK_V1_1 = Path.of("src/main/resources/db/rollback/V1_1__drop_orders_schema.sql");
    private static final Path ROLLBACK_V1_2 = Path.of("src/main/resources/db/rollback/V1_2__drop_saga_tables.sql");
    private static final Path ROLLBACK_V1_3 = Path.of("src/main/resources/db/rollback/V1_3__drop_order_tables.sql");
    private static final Path ROLLBACK_V1_4 = Path.of("src/main/resources/db/rollback/V1_4__revert_q2r_saga_stabilization.sql");
    private static final Path ROLLBACK_V1_5 = Path.of("src/main/resources/db/rollback/V1_5__revert_audit_entries.sql");
    private static final Path ROLLBACK_V1_6 = Path.of("src/main/resources/db/rollback/V1_6__drop_fulfillment_orchestrator.sql");
    private static final Path ROLLBACK_V1_7 = Path.of("src/main/resources/db/rollback/V1_7__drop_change_orders_and_delivery_audit.sql");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private FulfillmentOrchestratorService fulfillmentOrchestrator;
    @Autowired
    private ChangeOrderService changeOrderService;
    @Autowired
    private DeliveryAuditService deliveryAuditService;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("V1_7 migrate -> append-only triggers -> non-CASCADE rollback -> re-migrate pinned to .target('1.7') + full chain rollback")
    void v17MigrateRollbackRemigrateAndFullChainRollback() throws Exception {
        String rollbackV17Sql = Files.readString(ROLLBACK_V1_7);
        assertThat(rollbackV17Sql.toUpperCase()).doesNotContain("CASCADE");

        try (var isolated = new PostgreSQLContainer("postgres:16-alpine")) {
            isolated.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("orders").defaultSchema("orders")
                    .target("1.7")
                    .baselineOnMigrate(false)
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(7);
            flyway.validate();
            assertThat(Arrays.stream(flyway.info().applied())
                    .filter(i -> i.getVersion() != null)
                    .map(i -> i.getVersion().getVersion()))
                    .containsExactly("1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7");
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var connection = DriverManager.getConnection(
                    isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword());
                 Statement statement = connection.createStatement()) {
                assertThat(tables(statement)).contains("delivery_audit_entries");
                assertThat(hasColumn(statement, "orders", "parent_order_id")).isTrue();
                assertThat(hasColumn(statement, "orders", "change_action")).isTrue();
                assertThat(hasColumn(statement, "orders", "change_reason")).isTrue();
                assertThat(hasColumn(statement, "orders", "fulfilled_at")).isTrue();

                // Non-CASCADE V1_7 rollback reverts cleanly to V1_6
                statement.execute(rollbackV17Sql);
                assertThat(tables(statement)).doesNotContain("delivery_audit_entries");
                assertThat(hasColumn(statement, "orders", "parent_order_id")).isFalse();
                assertThat(hasColumn(statement, "orders", "fulfilled_at")).isFalse();
                assertThat(tables(statement)).contains("fulfillment_requests", "fulfillment_step_log");

                // Re-migrate pinned to dot-notation 1.7 cleanly recreates V1_7
                Flyway remigrate = Flyway.configure()
                        .dataSource(isolated.getJdbcUrl(), isolated.getUsername(), isolated.getPassword())
                        .locations("classpath:db/migration")
                        .schemas("orders").defaultSchema("orders")
                        .target("1.7")
                        .baselineOnMigrate(false)
                        .load();
                assertThat(remigrate.migrate().migrationsExecuted).isEqualTo(1);
                remigrate.validate();
                assertThat(tables(statement)).contains("delivery_audit_entries");
                assertThat(hasColumn(statement, "orders", "parent_order_id")).isTrue();

                // Full chain rollback V1_7 -> V1_1 removes orders schema cleanly without CASCADE
                statement.execute(rollbackV17Sql);
                statement.execute(Files.readString(ROLLBACK_V1_6));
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
    @DisplayName("End-to-end PG16: pre-PNR cancel, post-PNR 409 PNR_CROSSED, post-PNR change order, and OrderFulfilled audit")
    void endToEndChangeOrderAndDeliveryAuditOnPostgres16() {
        String tenant = "tenant-pg16-467";
        UUID orderId = UUID.randomUUID();
        UUID linePrePnrId = UUID.randomUUID();
        UUID linePostPnrId = UUID.randomUUID();
        Instant now = Instant.now();

        Order order = new Order(
                orderId, tenant, OrderSourceType.QUOTE, "quote-467-" + orderId, 0,
                "cust-467", "USD", new BigDecimal("2000.00"), OrderState.IN_FULFILLMENT,
                null, null, 0L, now, now, null, null);
        assertThat(orderRepository.insertIfAbsent(order)).isTrue();
        orderRepository.insertLines(List.of(
                new OrderLine(linePrePnrId, orderId, tenant, 1, "ql-1", "SKU-1", "Addon", 1,
                        new BigDecimal("1000.00"), new BigDecimal("1000.00"), OrderLineState.PENDING, 0L, now, now),
                new OrderLine(linePostPnrId, orderId, tenant, 2, "ql-2", "SKU-2", "Core", 1,
                        new BigDecimal("1000.00"), new BigDecimal("1000.00"), OrderLineState.PENDING, 0L, now, now)
        ));

        // 1. Pre-PNR cancel succeeds on line 1
        changeOrderService.reviseOrCancelInFlightLine(
                new InFlightLineRevisionRequest(tenant, orderId, linePrePnrId, true, null, null, "drop addon", "user:oid-1"));
        assertThat(jdbc.queryForObject("SELECT state FROM orders.order_lines WHERE id = ?", String.class, linePrePnrId))
                .isEqualTo("CANCELLED");

        // 2. Drive line 2 past PNR and to DELIVERED -> in-flight mutation fails 409 PNR_CROSSED
        FulfillmentRequest req = fulfillmentOrchestrator.startLineFulfillment(tenant, orderId, linePostPnrId);
        fulfillmentOrchestrator.handleStepSuccess(tenant, req.id(), FulfillmentStep.RESERVE_ENTITLEMENT, "ok");
        fulfillmentOrchestrator.handleStepSuccess(tenant, req.id(), FulfillmentStep.PROVISION_TENANT_RESOURCE, "ok");

        assertThatThrownBy(() -> changeOrderService.reviseOrCancelInFlightLine(
                new InFlightLineRevisionRequest(tenant, orderId, linePostPnrId, true, null, null, "too late", "user:oid-1")))
                .isInstanceOf(PnrCrossedException.class);

        fulfillmentOrchestrator.handleStepSuccess(tenant, req.id(), FulfillmentStep.DISPATCH_ACTIVATION, "ok");
        fulfillmentOrchestrator.handleStepSuccess(tenant, req.id(), FulfillmentStep.CONFIRM_DELIVERY, "ok");

        // 3. Evaluate OrderFulfilled: line 1 CANCELLED, line 2 DELIVERED -> header FULFILLED + ORDER_FULFILLED audit
        FulfillmentEvaluationResult eval = deliveryAuditService.evaluateAndMarkOrderFulfilled(tenant, orderId, "user:oid-1");
        assertThat(eval.fulfilled()).isTrue();
        assertThat(eval.transitionedNow()).isTrue();

        List<DeliveryAuditEntry> audit = deliveryAuditService.listOrderAudit(tenant, orderId);
        assertThat(audit).extracting(deliveryAuditEntry -> deliveryAuditEntry.milestone())
                .containsExactly(DeliveryMilestone.IN_FLIGHT_REVISED, DeliveryMilestone.ORDER_FULFILLED);

        // Append-only trigger rejects UPDATE / DELETE on orders.delivery_audit_entries
        assertThatThrownBy(() -> jdbc.update("UPDATE orders.delivery_audit_entries SET detail = 'tampered' WHERE order_id = ?", orderId))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM orders.delivery_audit_entries WHERE order_id = ?", orderId))
                .hasMessageContaining("append-only");

        // 4. Create post-PNR linked change order leaving original delivered line untouched
        OrderHeaderRecord changeOrder = changeOrderService.createChangeOrder(new CreateChangeOrderRequest(
                tenant, orderId, ChangeOrderAction.MODIFY, 1, "Upgrade tier post-delivery", "user:oid-1",
                List.of(new ChangeOrderLineInput("ql-upg", "SKU-2", "Core Enterprise", 2, new BigDecimal("1500.00"), null))));
        assertThat(changeOrder.parentOrderId()).isEqualTo(orderId);
        assertThat(changeOrder.changeAction()).isEqualTo(ChangeOrderAction.MODIFY);
        assertThat(jdbc.queryForObject("SELECT state FROM orders.order_lines WHERE id = ?", String.class, linePostPnrId))
                .isEqualTo("DELIVERED");
        assertThat(deliveryAuditService.listOrderAudit(tenant, changeOrder.id()))
                .extracting(deliveryAuditEntry -> deliveryAuditEntry.milestone())
                .containsExactly(DeliveryMilestone.CHANGE_ORDER_CREATED);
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
