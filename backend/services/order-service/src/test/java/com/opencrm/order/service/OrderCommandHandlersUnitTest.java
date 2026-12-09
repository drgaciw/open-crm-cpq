package com.opencrm.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderCancellationFence;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.event.OrderCommandKafkaListener;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderOptimisticLockException;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.engine.OrderReplySagaListener;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaCommand;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.support.MutableClock;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Unit tests for DRG-464 {@link SubmitOrderCommandHandler}, {@link CancelOrderCommandHandler},
 * {@link OutboxSagaCommandPort}, {@link OrderCommandKafkaListener}, and {@link OrderReplySagaListener}.
 */
@DisplayName("DRG-464: SubmitOrder / CancelOrder handlers, outbox ports, and Kafka listeners")
class OrderCommandHandlersUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-07T15:00:00Z");

    private InMemoryOrderRepository orderRepository;
    private Set<String> inboxKeys;
    private OutboxEventPublisher outboxEventPublisher;
    private OrderEventPublisher orderEventPublisher;
    private MutableClock clock;
    private SubmitOrderCommandHandler submitHandler;
    private CancelOrderCommandHandler cancelHandler;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        orderRepository = new InMemoryOrderRepository();
        inboxKeys = new HashSet<>();
        outboxEventPublisher = mock(OutboxEventPublisher.class);
        orderEventPublisher = new OrderEventPublisher(outboxEventPublisher);
        clock = new MutableClock(NOW);
        submitHandler = new SubmitOrderCommandHandler(
                orderRepository, (ns, key) -> inboxKeys.add(ns + ":" + key), orderEventPublisher, clock);
        cancelHandler = new CancelOrderCommandHandler(
                orderRepository, (ns, key) -> inboxKeys.add(ns + ":" + key), orderEventPublisher, clock);
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    }

    @Test
    @DisplayName("SubmitOrder with non-empty lines creates SUBMITTED order + 1:1 PENDING lines and publishes OrderSubmitted once")
    void submitHappyPathAndIdempotentReplay() {
        String sagaId = UUID.randomUUID().toString();
        String cmdId = UUID.randomUUID().toString();
        SubmitOrderCommand command = new SubmitOrderCommand(
                cmdId, sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(1800),
                "tenant-a", "quote-100", "cust-1", "USD", new BigDecimal("2500.00"),
                List.of(
                        new SubmitOrderCommand.OrderLineInput("l1", "SKU-A", "Plan A", 2, new BigDecimal("1000.00"), new BigDecimal("2000.00")),
                        new SubmitOrderCommand.OrderLineInput("l2", "SKU-B", "Addon B", 1, new BigDecimal("500.00"), new BigDecimal("500.00"))
                ));

        SubmitOrderCommandHandler.Result res = submitHandler.handle(command);

        assertThat(res.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);
        assertThat(res.order().state()).isEqualTo(OrderState.SUBMITTED);
        assertThat(res.order().sourceType()).isEqualTo(OrderSourceType.QUOTE);
        assertThat(res.order().sourceId()).isEqualTo("quote-100");
        assertThat(res.order().sourceAmendmentNo()).isZero();
        List<OrderLine> lines = orderRepository.findLinesByOrderId(res.order().id());
        assertThat(lines).hasSize(2);
        assertThat(lines).extracting(OrderLine::lineNo, OrderLine::productExternalId, OrderLine::state)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(1, "SKU-A", OrderLineState.PENDING),
                        org.assertj.core.groups.Tuple.tuple(2, "SKU-B", OrderLineState.PENDING));

        ArgumentCaptor<OrderSubmittedEvent> captor = ArgumentCaptor.forClass(OrderSubmittedEvent.class);
        verify(outboxEventPublisher, times(1)).publish(
                eq(OrderEventPublisher.AGGREGATE_TYPE),
                eq(res.order().id().toString()),
                eq(EventContractRegistry.ORDER_SUBMITTED_V1),
                captor.capture());
        OrderSubmittedEvent emitted = captor.getValue();
        assertThat(emitted.commandId()).isEqualTo(cmdId);
        assertThat(emitted.sagaId()).isEqualTo(sagaId);
        assertThat(emitted.stepId()).isEqualTo("SUBMIT_ORDER");
        assertThat(emitted.attempt()).isEqualTo(1);
        assertThat(emitted.lineCount()).isEqualTo(2);

        // Duplicate same commandId -> inbox duplicate, zero additional OrderSubmitted events
        assertThat(submitHandler.handle(command).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        verify(outboxEventPublisher, times(1)).publish(any(), any(), eq(EventContractRegistry.ORDER_SUBMITTED_V1), any());

        // DRG-1018 Defect #1: Retry with new commandId & attempt=2 for same quoteId preserves 1 Order / 2 OrderLines
        // AND emits a correlated OrderSubmitted reply carrying the new commandId & attempt so saga retries recover.
        String retryCmdId = UUID.randomUUID().toString();
        SubmitOrderCommand replayNewCmd = new SubmitOrderCommand(
                retryCmdId, sagaId, "SUBMIT_ORDER", 2, NOW.plusSeconds(1800),
                "tenant-a", "quote-100", "cust-1", "USD", new BigDecimal("2500.00"), command.lineItems());
        SubmitOrderCommandHandler.Result retryRes = submitHandler.handle(replayNewCmd);
        assertThat(retryRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.DUPLICATE);
        assertThat(retryRes.order().id()).isEqualTo(res.order().id());
        assertThat(orderRepository.ordersById).hasSize(1);
        assertThat(orderRepository.findLinesByOrderId(res.order().id())).hasSize(2);

        ArgumentCaptor<OrderSubmittedEvent> retryCaptor = ArgumentCaptor.forClass(OrderSubmittedEvent.class);
        verify(outboxEventPublisher, times(2)).publish(
                eq(OrderEventPublisher.AGGREGATE_TYPE),
                eq(res.order().id().toString()),
                eq(EventContractRegistry.ORDER_SUBMITTED_V1),
                retryCaptor.capture());
        OrderSubmittedEvent retryReply = retryCaptor.getAllValues().get(1);
        assertThat(retryReply.commandId()).isEqualTo(retryCmdId);
        assertThat(retryReply.sagaId()).isEqualTo(sagaId);
        assertThat(retryReply.stepId()).isEqualTo("SUBMIT_ORDER");
        assertThat(retryReply.attempt()).isEqualTo(2);
        assertThat(retryReply.orderId()).isEqualTo(res.order().id().toString());
        assertThat(retryReply.lineCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("DRG-1018 Defect #2: CancelOrder before delayed SubmitOrder persists cancellation fence and rejects late SubmitOrder")
    void cancelBeforeSubmitPersistsFenceAndBlocksLateSubmit() {
        String sagaId = UUID.randomUUID().toString();
        String quoteId = "quote-fenced-1";

        // 1. CancelOrder arrives first (timed-out forward step never consumed yet)
        CancelOrderCommand earlyCancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(60),
                "tenant-a", quoteId, null, "Forward SubmitOrder timed out");
        CancelOrderCommandHandler.Result cancelRes = cancelHandler.handle(earlyCancel);
        assertThat(cancelRes.outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED_NO_OP);
        assertThat(orderRepository.findCancellationFence(OrderSourceType.QUOTE, quoteId, 0)).isPresent();

        // 2. Delayed SubmitOrder arrives later -> rejected with ORDER_CANCELLED_FENCE; zero zombie order created
        String lateCmdId = UUID.randomUUID().toString();
        SubmitOrderCommand lateSubmit = new SubmitOrderCommand(
                lateCmdId, sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(60),
                "tenant-a", quoteId, "cust-1", "USD", new BigDecimal("500.00"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, new BigDecimal("500.00"), new BigDecimal("500.00"))));
        SubmitOrderCommandHandler.Result lateRes = submitHandler.handle(lateSubmit);
        assertThat(lateRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(lateRes.rejectionCode()).isEqualTo("ORDER_CANCELLED_FENCE");
        assertThat(orderRepository.ordersById).isEmpty();
        verify(outboxEventPublisher, never()).publish(any(), any(), eq(EventContractRegistry.ORDER_SUBMITTED_V1), any());

        ArgumentCaptor<OrderSubmissionRejectedEvent> rejCaptor = ArgumentCaptor.forClass(OrderSubmissionRejectedEvent.class);
        verify(outboxEventPublisher, times(1)).publish(
                any(), any(), eq(EventContractRegistry.ORDER_SUBMISSION_REJECTED_V1), rejCaptor.capture());
        assertThat(rejCaptor.getValue().commandId()).isEqualTo(lateCmdId);
        assertThat(rejCaptor.getValue().reasonCode()).isEqualTo("ORDER_CANCELLED_FENCE");
        assertThat(rejCaptor.getValue().retryable()).isFalse();

        // 3. Cross-tenant SubmitOrder against fenced quote -> TENANT_MISMATCH
        SubmitOrderCommand crossTenantLate = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW.plusSeconds(60),
                "tenant-b", quoteId, "cust-2", "USD", BigDecimal.TEN, lateSubmit.lineItems());
        SubmitOrderCommandHandler.Result crossTenantRes = submitHandler.handle(crossTenantLate);
        assertThat(crossTenantRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(crossTenantRes.rejectionCode()).isEqualTo("TENANT_MISMATCH");

        // 4. Expired SubmitOrder command deadline -> COMMAND_EXPIRED without creating an order
        SubmitOrderCommand expiredSubmit = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW.minusSeconds(1),
                "tenant-a", "quote-expired-1", "cust-1", "USD", BigDecimal.TEN, lateSubmit.lineItems());
        SubmitOrderCommandHandler.Result expiredRes = submitHandler.handle(expiredSubmit);
        assertThat(expiredRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(expiredRes.rejectionCode()).isEqualTo("COMMAND_EXPIRED");
        assertThat(orderRepository.ordersById).isEmpty();
    }

    @Test
    @DisplayName("DRG-1018 Defect #1/#2: Retry SubmitOrder against already-CANCELLED order rejects with ORDER_CANCELLED_FENCE instead of emitting OrderSubmitted")
    void retrySubmitAfterCancelledOrderRejectsWithFence() {
        String sagaId = UUID.randomUUID().toString();
        SubmitOrderCommand submit = new SubmitOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(60),
                "tenant-a", "quote-cancelled-retry", "cust-1", "USD", BigDecimal.TEN,
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, BigDecimal.TEN, BigDecimal.TEN)));
        assertThat(submitHandler.handle(submit).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);

        CancelOrderCommand cancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(60),
                "tenant-a", "quote-cancelled-retry", null, "Compensated");
        assertThat(cancelHandler.handle(cancel).outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED);

        SubmitOrderCommand lateRetry = new SubmitOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 2, NOW.plusSeconds(60),
                "tenant-a", "quote-cancelled-retry", "cust-1", "USD", BigDecimal.TEN, submit.lineItems());
        SubmitOrderCommandHandler.Result res = submitHandler.handle(lateRetry);
        assertThat(res.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(res.rejectionCode()).isEqualTo("ORDER_CANCELLED_FENCE");
        verify(outboxEventPublisher, times(1)).publish(any(), any(), eq(EventContractRegistry.ORDER_SUBMITTED_V1), any());
    }

    @Test
    @DisplayName("SubmitOrder with null/empty lineItems places order ON_HOLD (MISSING_SOURCE_DATA); repair releases hold to SUBMITTED")
    void missingLineItemsHoldAndRepairRelease() {
        String sagaId = UUID.randomUUID().toString();
        SubmitOrderCommand missingLines = new SubmitOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 1, NOW.plusSeconds(1800),
                "tenant-a", "quote-hold", "cust-1", "USD", new BigDecimal("1000.00"), null);

        SubmitOrderCommandHandler.Result heldRes = submitHandler.handle(missingLines);
        assertThat(heldRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.HELD_MISSING_SOURCE_DATA);
        assertThat(heldRes.order().state()).isEqualTo(OrderState.ON_HOLD);
        assertThat(heldRes.order().holdReason()).isEqualTo(OrderHoldReason.MISSING_SOURCE_DATA);
        assertThat(heldRes.order().preHoldState()).isEqualTo(OrderState.SUBMITTED);
        assertThat(orderRepository.findLinesByOrderId(heldRes.order().id())).isEmpty();
        verify(outboxEventPublisher, never()).publish(any(), any(), eq(EventContractRegistry.ORDER_SUBMITTED_V1), any());

        // Repair delivery supplying lineItems releases hold
        SubmitOrderCommand repair = new SubmitOrderCommand(
                UUID.randomUUID().toString(), sagaId, "SUBMIT_ORDER", 2, NOW.plusSeconds(1800),
                "tenant-a", "quote-hold", "cust-1", "USD", new BigDecimal("1000.00"),
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Core", 1, new BigDecimal("1000.00"), new BigDecimal("1000.00"))));

        SubmitOrderCommandHandler.Result released = submitHandler.handle(repair);
        assertThat(released.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.HOLD_RELEASED_AND_SUBMITTED);
        assertThat(released.order().id()).isEqualTo(heldRes.order().id());
        assertThat(released.order().state()).isEqualTo(OrderState.SUBMITTED);
        assertThat(released.order().holdReason()).isNull();
        assertThat(orderRepository.findLinesByOrderId(released.order().id())).hasSize(1);
        verify(outboxEventPublisher, times(1)).publish(any(), any(), eq(EventContractRegistry.ORDER_SUBMITTED_V1), any());
    }

    @Test
    @DisplayName("SubmitOrder rejects invalid commands and cross-tenant collisions with OrderSubmissionRejected")
    void submitRejectsInvalidAndCrossTenant() {
        SubmitOrderCommand invalid = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", " ", "cust-1", "USD", BigDecimal.TEN, List.of());
        SubmitOrderCommandHandler.Result badRes = submitHandler.handle(invalid);
        assertThat(badRes.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(badRes.rejectionCode()).isEqualTo("INVALID_COMMAND");

        // Seed order under tenant-a
        SubmitOrderCommand tenantA = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", "quote-shared", "cust-1", "USD", BigDecimal.TEN,
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, BigDecimal.TEN, BigDecimal.TEN)));
        assertThat(submitHandler.handle(tenantA).outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.SUBMITTED);

        // Tenant B submits for same quoteId -> rejected without mutating or leaking orderId
        SubmitOrderCommand tenantB = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-b", "quote-shared", "cust-2", "USD", BigDecimal.ONE,
                List.of(new SubmitOrderCommand.OrderLineInput("l2", "SKU-2", "Item2", 1, BigDecimal.ONE, BigDecimal.ONE)));
        SubmitOrderCommandHandler.Result crossTenant = submitHandler.handle(tenantB);
        assertThat(crossTenant.outcome()).isEqualTo(SubmitOrderCommandHandler.Outcome.REJECTED);
        assertThat(crossTenant.rejectionCode()).isEqualTo("TENANT_MISMATCH");

        ArgumentCaptor<OrderSubmissionRejectedEvent> rejCaptor =
                ArgumentCaptor.forClass(OrderSubmissionRejectedEvent.class);
        verify(outboxEventPublisher, times(2)).publish(
                any(), any(), eq(EventContractRegistry.ORDER_SUBMISSION_REJECTED_V1), rejCaptor.capture());
        OrderSubmissionRejectedEvent mismatchEvent = rejCaptor.getAllValues().get(1);
        assertThat(mismatchEvent.reasonCode()).isEqualTo("TENANT_MISMATCH");
        assertThat(mismatchEvent.orderId()).isNull();
    }

    @Test
    @DisplayName("CancelOrder cancels active orders, succeeds idempotently when absent/already cancelled, and rejects FULFILLED or cross-tenant")
    void cancelOrderPaths() {
        // 1. Never-created order -> idempotent no-op emitting OrderCancelled
        CancelOrderCommand noOp = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", "quote-never-created", null, "Timeout compensation");
        assertThat(cancelHandler.handle(noOp).outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED_NO_OP);

        // 2. Submit then cancel active order + PENDING lines
        SubmitOrderCommand submit = new SubmitOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", "quote-cancel", "cust-1", "USD", BigDecimal.TEN,
                List.of(new SubmitOrderCommand.OrderLineInput("l1", "SKU-1", "Item", 1, BigDecimal.TEN, BigDecimal.TEN)));
        Order created = submitHandler.handle(submit).order();

        // Cross-tenant cancel rejected
        CancelOrderCommand wrongTenant = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-b", "quote-cancel", null, "Attack");
        CancelOrderCommandHandler.Result crossTenant = cancelHandler.handle(wrongTenant);
        assertThat(crossTenant.outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.REJECTED);
        assertThat(crossTenant.rejectionCode()).isEqualTo("TENANT_MISMATCH");
        assertThat(orderRepository.findById(created.id()).orElseThrow().state()).isEqualTo(OrderState.SUBMITTED);

        // Legitimate cancel succeeds
        CancelOrderCommand cancel = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", "quote-cancel", null, "Saga rollback");
        assertThat(cancelHandler.handle(cancel).outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.CANCELLED);
        assertThat(orderRepository.findById(created.id()).orElseThrow().state()).isEqualTo(OrderState.CANCELLED);
        assertThat(orderRepository.findLinesByOrderId(created.id())).allMatch(l -> l.state() == OrderLineState.CANCELLED);

        // Already cancelled with new commandId succeeds idempotently
        CancelOrderCommand cancelAgain = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 2, NOW,
                "tenant-a", "quote-cancel", null, "Retry");
        assertThat(cancelHandler.handle(cancelAgain).outcome())
                .isEqualTo(CancelOrderCommandHandler.Outcome.ALREADY_CANCELLED);

        // FULFILLED order rejected
        UUID fulfilledId = UUID.randomUUID();
        orderRepository.insertIfAbsent(new Order(
                fulfilledId, "tenant-a", OrderSourceType.QUOTE, "quote-fulfilled", 0, "cust-1", "USD", BigDecimal.TEN,
                OrderState.FULFILLED, null, null, 0L, NOW, NOW, null, null));
        CancelOrderCommand cancelFulfilled = new CancelOrderCommand(
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), "SUBMIT_ORDER", 1, NOW,
                "tenant-a", "quote-fulfilled", fulfilledId.toString(), "Late cancel");
        CancelOrderCommandHandler.Result rejected = cancelHandler.handle(cancelFulfilled);
        assertThat(rejected.outcome()).isEqualTo(CancelOrderCommandHandler.Outcome.REJECTED);
        assertThat(rejected.rejectionCode()).isEqualTo("ORDER_ALREADY_FULFILLED");
    }

    @Test
    @DisplayName("OutboxSagaCommandPort publishes SUBMIT_ORDER_V1 and CANCEL_ORDER_V1 and logs future uncontracted steps")
    void outboxSagaCommandPortDispatchesContractedAndLogsUncontractedSteps() throws Exception {
        OutboxSagaCommandPort port = new OutboxSagaCommandPort(outboxEventPublisher, objectMapper);
        QuoteAcceptedEvent quote = new QuoteAcceptedEvent("quote-55", NOW, "cust-55", new BigDecimal("500.00"), "USD");
        quote.setTenantId("tenant-a");
        quote.setLineItems(List.of(QuoteAcceptedEvent.LineItemSnapshot.builder()
                .lineUuid("line-1").productExternalId("SKU-55").productName("Pro").quantity(1)
                .unitPrice(new BigDecimal("500.00")).extendedAmount(new BigDecimal("500.00")).build()));
        String json = objectMapper.writeValueAsString(quote);

        UUID submitCmdId = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        port.dispatch(new SagaCommand(submitCmdId, sagaId, "QUOTE_TO_REVENUE", "quote-55", "evt-1", "tenant-a",
                Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.FORWARD, "SUBMIT_ORDER", 1, NOW.plusSeconds(60), json));

        UUID cancelCmdId = UUID.randomUUID();
        port.dispatch(new SagaCommand(cancelCmdId, sagaId, "QUOTE_TO_REVENUE", "quote-55", "evt-1", "tenant-a",
                Q2rSagaStep.SUBMIT_ORDER, SagaStepDirection.COMPENSATION, "CANCEL_ORDER", 1, NOW.plusSeconds(60), json));

        // Future uncontracted step logs only
        port.dispatch(new SagaCommand(UUID.randomUUID(), sagaId, "QUOTE_TO_REVENUE", "quote-55", "evt-1", "tenant-a",
                Q2rSagaStep.CREATE_BILLING_SCHEDULE, SagaStepDirection.FORWARD, "CREATE_BILLING_SCHEDULE", 1, NOW.plusSeconds(60), json));

        verify(outboxEventPublisher, times(1)).publish(
                eq(OutboxSagaCommandPort.AGGREGATE_TYPE), eq("quote-55"),
                eq(EventContractRegistry.SUBMIT_ORDER_V1), any(SubmitOrderCommand.class), eq(submitCmdId));
        verify(outboxEventPublisher, times(1)).publish(
                eq(OutboxSagaCommandPort.AGGREGATE_TYPE), eq("quote-55"),
                eq(EventContractRegistry.CANCEL_ORDER_V1), any(CancelOrderCommand.class), eq(cancelCmdId));
    }

    @Test
    @DisplayName("Kafka command and reply listeners reject unreadable payloads as NonRetryableEventException and dispatch valid messages")
    void kafkaListenersParseAndDispatch() throws Exception {
        OrderCommandKafkaListener commandListener = new OrderCommandKafkaListener(objectMapper, submitHandler, cancelHandler);
        assertThatThrownBy(() -> commandListener.onSubmitOrder(new ConsumerRecord<>(KafkaTopics.ORDER_COMMAND_SUBMIT, 0, 0, "k", "{bad")))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> commandListener.onCancelOrder(new ConsumerRecord<>(KafkaTopics.ORDER_COMMAND_CANCEL, 0, 0, "k", " ")))
                .isInstanceOf(NonRetryableEventException.class);

        QuoteToRevenueSagaEngine engine = mock(QuoteToRevenueSagaEngine.class);
        OrderReplySagaListener replyListener = new OrderReplySagaListener(objectMapper, engine);
        assertThatThrownBy(() -> replyListener.onOrderSubmitted(new ConsumerRecord<>(KafkaTopics.ORDER_SUBMITTED, 0, 0, "k", "{bad")))
                .isInstanceOf(NonRetryableEventException.class);

        UUID sagaId = UUID.randomUUID();
        UUID cmdId = UUID.randomUUID();
        OrderSubmittedEvent submittedEvent = new OrderSubmittedEvent(
                cmdId.toString(), sagaId.toString(), "SUBMIT_ORDER", 1, "tenant-a",
                UUID.randomUUID().toString(), "QUOTE", "quote-1", 0, "cust-1", "USD", BigDecimal.TEN, "SUBMITTED", 1, NOW);
        replyListener.onOrderSubmitted(new ConsumerRecord<>(
                KafkaTopics.ORDER_SUBMITTED, 0, 0, "quote-1", objectMapper.writeValueAsString(submittedEvent)));

        ArgumentCaptor<SagaStepReply> replyCaptor = ArgumentCaptor.forClass(SagaStepReply.class);
        verify(engine).handleReply(replyCaptor.capture());
        assertThat(replyCaptor.getValue().sagaId()).isEqualTo(sagaId);
        assertThat(replyCaptor.getValue().step()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        assertThat(replyCaptor.getValue().direction()).isEqualTo(SagaStepDirection.FORWARD);
        assertThat(replyCaptor.getValue().status()).isEqualTo(SagaStepReply.ReplyStatus.SUCCEEDED);
    }

    private static final class InMemoryOrderRepository implements OrderRepository {
        final Map<UUID, Order> ordersById = new HashMap<>();
        final Map<UUID, List<OrderLine>> linesByOrder = new HashMap<>();
        final Map<String, OrderCancellationFence> fencesByKey = new HashMap<>();

        @Override
        public boolean insertCancellationFenceIfAbsent(OrderCancellationFence fence) {
            String key = fence.sourceType().name() + ":" + fence.sourceId() + ":" + fence.sourceAmendmentNo();
            return fencesByKey.putIfAbsent(key, fence) == null;
        }

        @Override
        public Optional<OrderCancellationFence> findCancellationFence(
                OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
            String key = sourceType.name() + ":" + sourceId + ":" + sourceAmendmentNo;
            return Optional.ofNullable(fencesByKey.get(key));
        }

        @Override
        public boolean insertIfAbsent(Order order) {
            boolean duplicate = ordersById.values().stream().anyMatch(o ->
                    Objects.equals(o.tenantId(), order.tenantId())
                            && o.sourceType() == order.sourceType()
                            && Objects.equals(o.sourceId(), order.sourceId())
                            && o.sourceAmendmentNo() == order.sourceAmendmentNo());
            if (duplicate) {
                return false;
            }
            ordersById.put(order.id(), order);
            return true;
        }

        @Override
        public Order updateWithOptimisticLock(Order order, long expectedVersion) {
            Order current = ordersById.get(order.id());
            if (current == null || current.version() != expectedVersion) {
                throw new OrderOptimisticLockException(order.id(), expectedVersion);
            }
            Order updated = new Order(
                    order.id(), order.tenantId(), order.sourceType(), order.sourceId(), order.sourceAmendmentNo(),
                    order.customerId(), order.currencyCode(), order.totalAmount(), order.state(), order.holdReason(),
                    order.preHoldState(), expectedVersion + 1, order.createdAt(), order.updatedAt(),
                    order.cancelledAt(), order.cancelReason());
            ordersById.put(order.id(), updated);
            return updated;
        }

        @Override
        public Optional<Order> findById(UUID id) {
            return Optional.ofNullable(ordersById.get(id));
        }

        @Override
        public Optional<Order> findBySource(String tenantId, OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
            return ordersById.values().stream()
                    .filter(o -> Objects.equals(o.tenantId(), tenantId)
                            && o.sourceType() == sourceType
                            && Objects.equals(o.sourceId(), sourceId)
                            && o.sourceAmendmentNo() == sourceAmendmentNo)
                    .findFirst();
        }

        @Override
        public Optional<Order> findBySourceAnyTenant(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
            return ordersById.values().stream()
                    .filter(o -> o.sourceType() == sourceType
                            && Objects.equals(o.sourceId(), sourceId)
                            && o.sourceAmendmentNo() == sourceAmendmentNo)
                    .findFirst();
        }

        @Override
        public void insertLines(List<OrderLine> lines) {
            for (OrderLine line : lines) {
                linesByOrder.computeIfAbsent(line.orderId(), k -> new ArrayList<>()).add(line);
            }
        }

        @Override
        public List<OrderLine> findLinesByOrderId(UUID orderId) {
            return List.copyOf(linesByOrder.getOrDefault(orderId, List.of()));
        }

        @Override
        public int cancelPendingLines(UUID orderId, Instant now) {
            List<OrderLine> existing = linesByOrder.get(orderId);
            if (existing == null) {
                return 0;
            }
            int count = 0;
            for (int i = 0; i < existing.size(); i++) {
                OrderLine l = existing.get(i);
                if (l.state() == OrderLineState.PENDING) {
                    existing.set(i, new OrderLine(
                            l.id(), l.orderId(), l.tenantId(), l.lineNo(), l.sourceLineUuid(),
                            l.productExternalId(), l.productName(), l.quantity(), l.unitPrice(), l.netAmount(),
                            OrderLineState.CANCELLED, l.version() + 1, l.createdAt(), now));
                    count++;
                }
            }
            return count;
        }
    }
}
