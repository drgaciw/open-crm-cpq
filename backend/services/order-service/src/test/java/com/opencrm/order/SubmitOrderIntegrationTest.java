package com.opencrm.order;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.service.CancelOrderCommandHandler;
import com.opencrm.order.service.SubmitOrderCommandHandler;
import com.opencrm.security.test.TestJwtDecoderConfiguration;
import com.opencrm.security.test.TestTokens;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DRG-464 / BC-08-01 PostgreSQL 16 integration tests exercising real Flyway {@code V1_1..V1_3},
 * {@code JdbcOrderRepository}, {@code OutboxSagaCommandPort}, {@code OrderEventPublisher},
 * {@code SubmitOrderCommandHandler}, {@code CancelOrderCommandHandler}, and {@code QuoteToRevenueSagaEngine}.
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(properties = {"opencrm.security.jwt.issuer-uri=" + TestTokens.ISSUER})
@Import(TestJwtDecoderConfiguration.class)
@DisplayName("DRG-464: PostgreSQL 16 SubmitOrder, holds, compensation, idempotency, and Q2R saga wiring IT")
class SubmitOrderIntegrationTest {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl()
                + (POSTGRES.getJdbcUrl().contains("?") ? "&" : "?") + "currentSchema=orders");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired QuoteToRevenueSagaEngine sagaEngine;
    @Autowired SubmitOrderCommandHandler submitHandler;
    @Autowired CancelOrderCommandHandler cancelHandler;
    @Autowired OrderRepository orderRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void cleanTables() {
        jdbc.update("DELETE FROM orders.order_lines");
        jdbc.update("DELETE FROM orders.orders");
        jdbc.update("DELETE FROM orders.order_cancellation_fences");
        jdbc.update("DELETE FROM orders.saga_held_replies");
        jdbc.update("DELETE FROM orders.saga_step_log");
        jdbc.update("DELETE FROM orders.saga_instance");
        jdbc.update("DELETE FROM orders.outbox_events");
        jdbc.update("DELETE FROM orders.processed_events");
    }

    @Test
    void rollbackAfterReplyFlushReleasesClaimAndReplayCommitsOneOrder(
            @Autowired TransactionTemplate transactions, @Autowired EntityManager entityManager) {
        var command = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1,
                null, "tenant-a", "q-rollback", "cust-1", "USD", new BigDecimal("19.99"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-A", "Item", 1,
                        new BigDecimal("19.99"), new BigDecimal("19.99"))));

        transactions.executeWithoutResult(status -> {
            assertThat(submitHandler.handle(command).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);
            entityManager.flush();
            assertSubmissionRows(command.commandId(), 1);
            status.setRollbackOnly();
        });
        assertSubmissionRows(command.commandId(), 0);

        assertThat(submitHandler.handle(command).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);
        assertThat(submitHandler.handle(command).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        assertSubmissionRows(command.commandId(), 1);
        assertThat(jdbc.queryForObject("SELECT sum(net_amount) FROM orders.order_lines", BigDecimal.class))
                .isEqualByComparingTo(command.totalAmount());
    }

    private void assertSubmissionRows(String commandId, int expected) {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.processed_events WHERE consumer_group = ? AND event_id = ?",
                Integer.class, SubmitOrderCommandHandler.INBOX_NAMESPACE, commandId)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders", Integer.class)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_lines", Integer.class)).isEqualTo(expected);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.ORDER_SUBMITTED)).isEqualTo(expected);
    }

    @Test
    @DisplayName("end-to-end Q2R saga -> Outbox SubmitOrder -> Order SUBMITTED + 1:1 OrderLines + single OrderSubmitted -> saga advances")
    void endToEndQ2rSagaToSubmitOrderAndReplyAdvancement() throws Exception {
        String quoteId = "quote-e2e-" + UUID.randomUUID();
        QuoteAcceptedEvent quoteEvent = quoteWithLines(quoteId, "tenant-a");

        // 1. Q2R saga starts and writes SubmitOrder command to orders.outbox_events atomically
        SagaInstance saga = sagaEngine.startFromQuoteAccepted(quoteEvent, "evt-" + quoteId, "evt-" + quoteId);
        assertThat(saga.state()).isEqualTo(SagaState.RUNNING);
        assertThat(saga.currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);

        List<Map<String, Object>> cmdRows = jdbc.queryForList(
                "SELECT topic, aggregate_id, payload, published FROM orders.outbox_events WHERE topic = ?",
                KafkaTopics.ORDER_COMMAND_SUBMIT);
        assertThat(cmdRows).hasSize(1);
        assertThat(cmdRows.getFirst().get("aggregate_id")).isEqualTo(quoteId);
        assertThat(cmdRows.getFirst().get("published")).isEqualTo(false);

        SubmitOrderCommand submitCmd = objectMapper.readValue(
                (String) cmdRows.getFirst().get("payload"), SubmitOrderCommand.class);
        assertThat(submitCmd.sagaId()).isEqualTo(saga.id().toString());
        assertThat(submitCmd.quoteId()).isEqualTo(quoteId);
        assertThat(submitCmd.lineItems()).hasSize(2);

        // 2. SubmitOrderCommandHandler persists Order + 1:1 OrderLines + single OrderSubmitted outbox row
        SubmitOrderCommandHandler.Result submitted = submitHandler.handle(submitCmd);
        assertThat(submitted.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);
        Order persisted = orderRepository.findBySource("tenant-a", OrderSourceType.QUOTE, quoteId, 0).orElseThrow();
        assertThat(persisted.state()).isEqualTo(OrderState.SUBMITTED);
        List<OrderLine> lines = orderRepository.findLinesByOrderId(persisted.id());
        assertThat(lines).hasSize(2);
        assertThat(lines).allMatch(l -> l.state() == OrderLineState.PENDING);

        List<Map<String, Object>> submittedRows = jdbc.queryForList(
                "SELECT topic, aggregate_id, payload, published FROM orders.outbox_events WHERE topic = ?",
                KafkaTopics.ORDER_SUBMITTED);
        assertThat(submittedRows).hasSize(1);
        OrderSubmittedEvent replyEvent = objectMapper.readValue(
                (String) submittedRows.getFirst().get("payload"), OrderSubmittedEvent.class);
        assertThat(replyEvent.orderId()).isEqualTo(persisted.id().toString());
        assertThat(replyEvent.lineCount()).isEqualTo(2);

        // 3. Same-commandId duplicate emits 0 extra outbox rows; new retry attempt (new commandId, attempt=2)
        // preserves 1 Order & 2 OrderLines AND emits a correlated OrderSubmitted reply for attempt=2 (DRG-1018 #1).
        assertThat(submitHandler.handle(submitCmd).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.ORDER_SUBMITTED)).isEqualTo(1);

        String retryCmdId = UUID.randomUUID().toString();
        SubmitOrderCommand replayNewCmd = new SubmitOrderCommand(
                retryCmdId, submitCmd.sagaId(), "SUBMIT_ORDER", 2, submitCmd.deadline(),
                submitCmd.tenantId(), submitCmd.quoteId(), submitCmd.customerId(), submitCmd.currencyCode(),
                submitCmd.totalAmount(), submitCmd.lineItems());
        assertThat(submitHandler.handle(replayNewCmd).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        sagaEngine.startFromQuoteAccepted(quoteEvent, "evt-dup-" + quoteId, "evt-dup-" + quoteId);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_lines", Integer.class)).isEqualTo(2);
        List<String> submittedPayloads = jdbc.queryForList(
                "SELECT payload FROM orders.outbox_events WHERE topic = ? ORDER BY id ASC",
                String.class, KafkaTopics.ORDER_SUBMITTED);
        assertThat(submittedPayloads).hasSize(2);
        OrderSubmittedEvent retryReplyEvent = objectMapper.readValue(submittedPayloads.get(1), OrderSubmittedEvent.class);
        assertThat(retryReplyEvent.commandId()).isEqualTo(retryCmdId);
        assertThat(retryReplyEvent.sagaId()).isEqualTo(submitCmd.sagaId());
        assertThat(retryReplyEvent.attempt()).isEqualTo(2);
        assertThat(retryReplyEvent.orderId()).isEqualTo(persisted.id().toString());
        assertThat(retryReplyEvent.lineCount()).isEqualTo(2);

        // 4. Reply advances Q2R saga past SUBMIT_ORDER to CREATE_BILLING_SCHEDULE
        SagaInstance advanced = sagaEngine.handleReply(SagaStepReply.succeeded(
                UUID.fromString(replyEvent.sagaId()),
                replyEvent.tenantId(),
                Q2rSagaStep.SUBMIT_ORDER,
                SagaStepDirection.FORWARD,
                replyEvent.attempt(),
                UUID.fromString(replyEvent.commandId()),
                replyEvent.commandId()));
        assertThat(advanced.state()).isEqualTo(SagaState.RUNNING);
        assertThat(advanced.currentStep()).isEqualTo(Q2rSagaStep.CREATE_BILLING_SCHEDULE);
        assertThat(advanced.completedSteps()).contains(Q2rSagaStep.SUBMIT_ORDER);
    }

    @Test
    @DisplayName("missing/empty lineItems holds order ON_HOLD (MISSING_SOURCE_DATA); repair releases to SUBMITTED with single outbox row")
    void missingLinesHoldAndRepairReleaseOnPostgres() {
        String quoteId = "quote-hold-" + UUID.randomUUID();
        SubmitOrderCommand emptyLines = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1,
                Instant.now().plusSeconds(600), "tenant-a", quoteId, "cust-1", "USD", new BigDecimal("500.00"), List.of());

        SubmitOrderCommandHandler.Result held = submitHandler.handle(emptyLines);
        assertThat(held.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.HELD_MISSING_SOURCE_DATA);
        Order storedHeld = orderRepository.findById(held.order().id()).orElseThrow();
        assertThat(storedHeld.state()).isEqualTo(OrderState.ON_HOLD);
        assertThat(storedHeld.holdReason()).isEqualTo(OrderHoldReason.MISSING_SOURCE_DATA);
        assertThat(storedHeld.preHoldState()).isEqualTo(OrderState.SUBMITTED);
        assertThat(orderRepository.findLinesByOrderId(storedHeld.id())).isEmpty();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.ORDER_SUBMITTED)).isZero();

        SubmitOrderCommand repair = new SubmitOrderCommand(
                UUID.randomUUID().toString(), emptyLines.sagaId(), "SUBMIT_ORDER", 2,
                Instant.now().plusSeconds(600), "tenant-a", quoteId, "cust-1", "USD", new BigDecimal("500.00"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-REPAIR", "Repaired SKU", 2,
                        new BigDecimal("250.00"), new BigDecimal("500.00"))));

        SubmitOrderCommandHandler.Result released = submitHandler.handle(repair);
        assertThat(released.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.HOLD_RELEASED_AND_SUBMITTED);
        Order storedSubmitted = orderRepository.findById(storedHeld.id()).orElseThrow();
        assertThat(storedSubmitted.state()).isEqualTo(OrderState.SUBMITTED);
        assertThat(storedSubmitted.holdReason()).isNull();
        assertThat(orderRepository.findLinesByOrderId(storedHeld.id())).hasSize(1);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.ORDER_SUBMITTED)).isEqualTo(1);
    }

    @Test
    @DisplayName("NULL tenant_id enforces PostgreSQL 16 UNIQUE NULLS NOT DISTINCT idempotency")
    void nullTenantIdEnforcesUniqueNullsNotDistinct() {
        String quoteId = "quote-null-tid-" + UUID.randomUUID();
        List<SubmitOrderCommand.OrderLineInput> lines = List.of(
                new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, BigDecimal.TEN, BigDecimal.TEN));

        SubmitOrderCommand first = new SubmitOrderCommand(
                UUID.randomUUID().toString(), null, "SUBMIT_ORDER", 1, null,
                null, quoteId, "cust-1", "USD", BigDecimal.TEN, lines);
        SubmitOrderCommand second = new SubmitOrderCommand(
                UUID.randomUUID().toString(), null, "SUBMIT_ORDER", 2, null,
                null, quoteId, "cust-1", "USD", BigDecimal.TEN, lines);

        assertThat(submitHandler.handle(first).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);
        assertThat(submitHandler.handle(second).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE source_id = ?", Integer.class, quoteId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("CancelOrder compensation cancels SUBMITTED order + lines, succeeds idempotently on absent/cancelled, rejects FULFILLED")
    void cancelOrderCompensationPathsOnPostgres() throws Exception {
        // Absent order -> idempotent no-op OrderCancelled
        String missingQuote = "quote-missing-" + UUID.randomUUID();
        CancelOrderCommand cancelMissing = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-a", missingQuote, null, "Timeout compensation");
        assertThat(cancelHandler.handle(cancelMissing).outcome())
                .isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED_NO_OP);

        // Active SUBMITTED order -> CANCELLED + lines CANCELLED + OrderCancelled outbox row
        String quoteId = "quote-cancel-" + UUID.randomUUID();
        SubmitOrderCommand submit = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-a", quoteId, "cust-1", "USD", BigDecimal.TEN,
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, BigDecimal.TEN, BigDecimal.TEN)));
        Order created = submitHandler.handle(submit).order();

        CancelOrderCommand cancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), submit.sagaId(), "SUBMIT_ORDER", 1, null,
                "tenant-a", quoteId, null, "Compensation rollback");
        assertThat(cancelHandler.handle(cancel).outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED);
        assertThat(orderRepository.findById(created.id()).orElseThrow().state()).isEqualTo(OrderState.CANCELLED);
        assertThat(orderRepository.findLinesByOrderId(created.id())).allMatch(l -> l.state() == OrderLineState.CANCELLED);

        List<String> cancelledPayloads = jdbc.queryForList(
                "SELECT payload FROM orders.outbox_events WHERE topic = ? ORDER BY id ASC",
                String.class, KafkaTopics.ORDER_CANCELLED);
        assertThat(cancelledPayloads).hasSize(2);
        OrderCancelledEvent cancelledEvent = objectMapper.readValue(cancelledPayloads.get(1), OrderCancelledEvent.class);
        assertThat(cancelledEvent.orderId()).isEqualTo(created.id().toString());
        assertThat(cancelledEvent.state()).isEqualTo("CANCELLED");

        // FULFILLED order cannot be cancelled
        String fulfilledQuote = "quote-fulfilled-" + UUID.randomUUID();
        Order fulfilled = new Order(
                UUID.randomUUID(), "tenant-a", OrderSourceType.QUOTE, fulfilledQuote, 0, "cust-1", "USD",
                BigDecimal.TEN, OrderState.FULFILLED, null, null, 0L, Instant.now(), Instant.now(), null, null);
        orderRepository.insertIfAbsent(fulfilled);

        CancelOrderCommand cancelFulfilled = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-a", fulfilledQuote, fulfilled.id().toString(), "Late cancel");
        CancelOrderCommandHandler.Result rej = cancelHandler.handle(cancelFulfilled);
        assertThat(rej.outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.REJECTED);
        assertThat(rej.rejectionCode()).isEqualTo("ORDER_ALREADY_FULFILLED");
        assertThat(orderRepository.findById(fulfilled.id()).orElseThrow().state()).isEqualTo(OrderState.FULFILLED);
        String rejJson = jdbc.queryForObject(
                "SELECT payload FROM orders.outbox_events WHERE topic = ?",
                String.class, KafkaTopics.ORDER_CANCELLATION_REJECTED);
        OrderCancellationRejectedEvent rejEvent = objectMapper.readValue(rejJson, OrderCancellationRejectedEvent.class);
        assertThat(rejEvent.reasonCode()).isEqualTo("ORDER_ALREADY_FULFILLED");
    }

    @Test
    @DisplayName("cross-tenant SubmitOrder and CancelOrder are rejected without mutating or leaking the existing order")
    void crossTenantNegativeTestsOnSubmitAndCancel() throws Exception {
        String quoteId = "quote-tenant-" + UUID.randomUUID();
        SubmitOrderCommand tenantA = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-a", quoteId, "cust-a", "USD", new BigDecimal("100.00"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-A", "A", 1, new BigDecimal("100.00"), new BigDecimal("100.00"))));
        Order created = submitHandler.handle(tenantA).order();

        SubmitOrderCommand tenantBSubmit = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-b", quoteId, "cust-b", "USD", BigDecimal.ONE,
                List.of(new SubmitOrderCommand.OrderLineInput("l2", "SKU-B", "B", 1, BigDecimal.ONE, BigDecimal.ONE)));
        assertThat(submitHandler.handle(tenantBSubmit).rejectionCode()).isEqualTo("TENANT_MISMATCH");

        CancelOrderCommand tenantBCancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, null,
                "tenant-b", quoteId, null, "Unauthorized cancel");
        assertThat(cancelHandler.handle(tenantBCancel).rejectionCode()).isEqualTo("TENANT_MISMATCH");

        // Tenant A's order and lines remain untouched
        Order stillIntact = orderRepository.findById(created.id()).orElseThrow();
        assertThat(stillIntact.tenantId()).isEqualTo("tenant-a");
        assertThat(stillIntact.state()).isEqualTo(OrderState.SUBMITTED);
        assertThat(orderRepository.findLinesByOrderId(created.id())).allMatch(l -> l.state() == OrderLineState.PENDING);

        OrderSubmissionRejectedEvent subRej = objectMapper.readValue(
                jdbc.queryForObject("SELECT payload FROM orders.outbox_events WHERE topic = ?",
                        String.class, KafkaTopics.ORDER_SUBMISSION_REJECTED),
                OrderSubmissionRejectedEvent.class);
        assertThat(subRej.reasonCode()).isEqualTo("TENANT_MISMATCH");
        assertThat(subRej.orderId()).isNull();

        OrderCancellationRejectedEvent canRej = objectMapper.readValue(
                jdbc.queryForObject("SELECT payload FROM orders.outbox_events WHERE topic = ?",
                        String.class, KafkaTopics.ORDER_CANCELLATION_REJECTED),
                OrderCancellationRejectedEvent.class);
        assertThat(canRej.reasonCode()).isEqualTo("TENANT_MISMATCH");
        assertThat(canRej.orderId()).isNull();
    }

    @Test
    @DisplayName("DRG-1018 #2: out-of-order CancelOrder persists atomic PostgreSQL cancellation fence blocking delayed SubmitOrder")
    void outOfOrderCancelOrderFencesDelayedSubmitOrderOnPostgres() throws Exception {
        String quoteId = "quote-pg-fence-" + UUID.randomUUID();
        String sagaId = UUID.randomUUID().toString();

        // 1. CancelOrder arrives first -> persists fence row and emits OrderCancelled
        CancelOrderCommand earlyCancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 1, null,
                "tenant-a", quoteId, null, "Timeout compensation before delayed SubmitOrder");
        assertThat(cancelHandler.handle(earlyCancel).outcome())
                .isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED_NO_OP);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.order_cancellation_fences WHERE source_id = ?",
                Integer.class, quoteId)).isEqualTo(1);

        // 2. Delayed SubmitOrder for the same quote -> rejected atomically with ORDER_CANCELLED_FENCE; zero zombie order
        String lateCmdId = UUID.randomUUID().toString();
        SubmitOrderCommand lateSubmit = new SubmitOrderCommand(
                lateCmdId, sagaId, "SUBMIT_ORDER", 1, Instant.now().plusSeconds(600),
                "tenant-a", quoteId, "cust-1", "USD", new BigDecimal("900.00"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1,
                        new BigDecimal("900.00"), new BigDecimal("900.00"))));
        SubmitOrderCommandHandler.Result lateRes = submitHandler.handle(lateSubmit);
        assertThat(lateRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(lateRes.rejectionCode()).isEqualTo("ORDER_CANCELLED_FENCE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE source_id = ?", Integer.class, quoteId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_lines", Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM orders.outbox_events WHERE topic = ?",
                Integer.class, KafkaTopics.ORDER_SUBMITTED)).isZero();

        String rejJson = jdbc.queryForObject(
                "SELECT payload FROM orders.outbox_events WHERE topic = ?",
                String.class, KafkaTopics.ORDER_SUBMISSION_REJECTED);
        OrderSubmissionRejectedEvent rejEvent = objectMapper.readValue(rejJson, OrderSubmissionRejectedEvent.class);
        assertThat(rejEvent.commandId()).isEqualTo(lateCmdId);
        assertThat(rejEvent.reasonCode()).isEqualTo("ORDER_CANCELLED_FENCE");
        assertThat(rejEvent.retryable()).isFalse();

        // 3. Cross-tenant SubmitOrder against fenced quote -> TENANT_MISMATCH
        SubmitOrderCommand crossTenant = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1,
                Instant.now().plusSeconds(600), "tenant-b", quoteId, "cust-b", "USD", BigDecimal.TEN,
                lateSubmit.lineItems());
        assertThat(submitHandler.handle(crossTenant).rejectionCode()).isEqualTo("TENANT_MISMATCH");
    }

    @Test
    @DisplayName("DRG-1018 #1: lost attempt-1 reply recovers cleanly when attempt-2 retry emits correlated OrderSubmitted")
    void lostAttemptOneReplyRecoversViaCorrelatedAttemptTwoReply() throws Exception {
        String quoteId = "quote-pg-retry-recover-" + UUID.randomUUID();
        QuoteAcceptedEvent quoteEvent = quoteWithLines(quoteId, "tenant-a");

        // 1. Saga starts and dispatches SubmitOrder attempt 1
        SagaInstance saga = sagaEngine.startFromQuoteAccepted(quoteEvent, "evt-" + quoteId, "evt-" + quoteId);
        String cmd1Json = jdbc.queryForObject(
                "SELECT payload FROM orders.outbox_events WHERE topic = ?",
                String.class, KafkaTopics.ORDER_COMMAND_SUBMIT);
        SubmitOrderCommand cmd1 = objectMapper.readValue(cmd1Json, SubmitOrderCommand.class);

        // 2. SubmitOrder attempt 1 commits order, but suppose its reply is lost before reaching the saga
        SubmitOrderCommandHandler.Result res1 = submitHandler.handle(cmd1);
        assertThat(res1.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);

        // 3. Simulate saga advancing to attempt 2 via retryable rejection/timeout; retry SubmitOrder arrives with cmd2 & attempt=2
        String retryCmdId = UUID.randomUUID().toString();
        SubmitOrderCommand cmd2 = new SubmitOrderCommand(
                retryCmdId, saga.id().toString(), "SUBMIT_ORDER", 2, Instant.now().plusSeconds(600),
                "tenant-a", quoteId, cmd1.customerId(), cmd1.currencyCode(), cmd1.totalAmount(), cmd1.lineItems());
        SubmitOrderCommandHandler.Result res2 = submitHandler.handle(cmd2);
        assertThat(res2.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        assertThat(res2.order().id()).isEqualTo(res1.order().id());

        // Still exactly 1 Order & 2 OrderLines, and 2 correlated OrderSubmitted events (attempt 1 and attempt 2)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.orders WHERE source_id = ?", Integer.class, quoteId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders.order_lines", Integer.class)).isEqualTo(2);
        List<String> replies = jdbc.queryForList(
                "SELECT payload FROM orders.outbox_events WHERE topic = ? ORDER BY id ASC",
                String.class, KafkaTopics.ORDER_SUBMITTED);
        assertThat(replies).hasSize(2);
        OrderSubmittedEvent reply2 = objectMapper.readValue(replies.get(1), OrderSubmittedEvent.class);
        assertThat(reply2.commandId()).isEqualTo(retryCmdId);
        assertThat(reply2.sagaId()).isEqualTo(saga.id().toString());
        assertThat(reply2.attempt()).isEqualTo(2);
        assertThat(reply2.orderId()).isEqualTo(res1.order().id().toString());
        assertThat(reply2.lineCount()).isEqualTo(2);
    }

    private static QuoteAcceptedEvent quoteWithLines(String quoteId, String tenantId) {
        QuoteAcceptedEvent event = new QuoteAcceptedEvent(
                quoteId, Instant.parse("2026-12-07T15:00:00Z"), "cust-1", new BigDecimal("2500.00"), "USD");
        event.setTenantId(tenantId);
        event.setLineItems(List.of(
                QuoteAcceptedEvent.LineItemSnapshot.builder()
                        .lineUuid("l1").productExternalId("SKU-A").productName("Plan A")
                        .quantity(2).unitPrice(new BigDecimal("1000.00")).extendedAmount(new BigDecimal("2000.00")).build(),
                QuoteAcceptedEvent.LineItemSnapshot.builder()
                        .lineUuid("l2").productExternalId("SKU-B").productName("Addon B")
                        .quantity(1).unitPrice(new BigDecimal("500.00")).extendedAmount(new BigDecimal("500.00")).build()
        ));
        return event;
    }
}
