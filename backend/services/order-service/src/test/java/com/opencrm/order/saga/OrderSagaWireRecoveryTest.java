package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventActorResolver;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.event.OrderCommandKafkaListener;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.OrderReplySagaListener;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.engine.SagaDeadlineSweeper;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.saga.support.SagaTestFixtures;
import com.opencrm.order.service.CancelOrderCommandHandler;
import com.opencrm.order.service.SubmitOrderCommandHandler;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Drive actual command and reply JSON through both listeners with controlled delivery order. */
@ExtendWith(MockitoExtension.class)
class OrderSagaWireRecoveryTest {
    @Mock private OrderRepository orders;
    @Mock private OutboxEventRepository outbox;
    @Mock private ObjectProvider<EventActorResolver> actors;
    @Captor private ArgumentCaptor<List<OrderLine>> lines;

    private final List<OutboxEvent> events = new ArrayList<>();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T12:00:00Z"));
    private final SagaProperties properties = new SagaProperties();
    private final InMemorySagaRepository sagas = new InMemorySagaRepository();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private OrderCommandKafkaListener commands;
    private OrderReplySagaListener replies;
    private SagaDeadlineSweeper sweeper;
    private SagaInstance saga;
    private Order submitted;

    @BeforeEach
    void submitAndDelayReply() {
        var claims = new HashSet<String>();
        SagaInboxClaimer inbox = (namespace, key) -> claims.add(namespace + "::" + key);
        when(outbox.save(any(OutboxEvent.class))).thenAnswer(invocation -> {
            OutboxEvent event = invocation.getArgument(0);
            events.add(event);
            return event;
        });
        var publisher = new OutboxEventPublisher(outbox, mapper, actors);
        var engine = new QuoteToRevenueSagaEngine(sagas, inbox, new OutboxSagaCommandPort(publisher, mapper),
                new DefaultContractRequirementPolicy(), properties, mapper, clock);
        sweeper = new SagaDeadlineSweeper(sagas, engine, properties, clock);
        replies = new OrderReplySagaListener(mapper, engine);
        var orderEvents = new OrderEventPublisher(publisher);
        commands = new OrderCommandKafkaListener(mapper,
                new SubmitOrderCommandHandler(orders, inbox, orderEvents, clock),
                new CancelOrderCommandHandler(orders, inbox, orderEvents, clock));

        var quote = SagaTestFixtures.quoteAccepted("q-7", "tenant-a", false);
        quote.setTotalAmount(new BigDecimal("22222.37"));
        quote.getLineItems().getFirst().setExtendedAmount(quote.getTotalAmount());
        saga = engine.startFromQuoteAccepted(quote, "accepted-7", "accepted-7");

        when(orders.insertIfAbsent(any())).thenReturn(true);
        commands.onSubmitOrder(record(0, KafkaTopics.ORDER_COMMAND_SUBMIT));
        var inserted = ArgumentCaptor.forClass(Order.class);
        verify(orders).insertIfAbsent(inserted.capture());
        submitted = inserted.getValue();
        assertThat(events).hasSize(2);
    }

    @Test
    void wrongCommandDoesNotAdvanceOrConsumeTheValidReply() throws Exception {
        var original = record(1, KafkaTopics.ORDER_SUBMITTED);
        var wrong = mapper.readValue(original.value(), ObjectNode.class).put("commandId", UUID.randomUUID().toString());
        replies.onOrderSubmitted(new ConsumerRecord<>(original.topic(), 0, 99, original.key(), wrong.toString()));
        assertThat(current()).isEqualTo(saga);
        replies.onOrderSubmitted(original);
        assertThat(current().currentStep()).isEqualTo(Q2rSagaStep.CREATE_BILLING_SCHEDULE);
    }

    @Test
    void retryRecoversLostReplyWithOriginalAmountsAndNoSecondOrderOrLines() throws Exception {
        when(orders.findBySourceAnyTenant(OrderSourceType.QUOTE, "q-7", 0)).thenReturn(Optional.of(submitted));
        verify(orders).insertLines(lines.capture());
        assertThat(lines.getValue()).singleElement().satisfies(line -> {
            assertThat(line.unitPrice()).isEqualByComparingTo("200.00");
            assertThat(line.netAmount()).isEqualByComparingTo("22222.37");
        });
        when(orders.findLinesByOrderId(submitted.id())).thenReturn(lines.getValue());
        // No second attempt has been dispatched yet. An early reply must not occupy its inbox slot.
        var early = mapper.readValue(record(1, KafkaTopics.ORDER_SUBMITTED).value(),
                ObjectNode.class).put("attempt", 2);
        replies.onOrderSubmitted(new ConsumerRecord<>(KafkaTopics.ORDER_SUBMITTED, 0, 98, "q-7", early.toString()));
        properties.setMaxRetries(1);
        clock.advance(properties.deadlineFor(Q2rSagaStep.SUBMIT_ORDER).plusSeconds(1));
        sweeper.sweepDueDeadlines();
        assertThat(events).hasSize(2);
        clock.advance(properties.backoffForAttempt(2));
        sweeper.sweepDueRetries();

        var retry = record(2, KafkaTopics.ORDER_COMMAND_SUBMIT);
        var payload = mapper.readValue(retry.value(), SubmitOrderCommand.class);
        assertThat(payload.attempt()).isEqualTo(2);
        assertThat(payload.commandId()).isEqualTo(events.get(2).getUuid()).isNotEqualTo(events.getFirst().getUuid());
        assertThat(payload.totalAmount()).isEqualByComparingTo("22222.37");
        commands.onSubmitOrder(retry);
        commands.onSubmitOrder(retry);
        verify(orders).insertIfAbsent(any());
        verify(orders).insertLines(any());
        assertThat(events).hasSize(4);

        replies.onOrderSubmitted(record(1, KafkaTopics.ORDER_SUBMITTED));
        assertThat(current().currentStep()).isEqualTo(Q2rSagaStep.SUBMIT_ORDER);
        var recovered = record(3, KafkaTopics.ORDER_SUBMITTED);
        var reply = mapper.readValue(recovered.value(), OrderSubmittedEvent.class);
        assertThat(reply.commandId()).isEqualTo(payload.commandId());
        assertThat(reply.orderId()).isEqualTo(submitted.id().toString());
        assertThat(reply.totalAmount()).isEqualByComparingTo("22222.37");
        assertThat(reply.currencyCode()).isEqualTo("USD");
        replies.onOrderSubmitted(recovered);
        var advanced = current();
        assertThat(advanced.currentStep()).isEqualTo(Q2rSagaStep.CREATE_BILLING_SCHEDULE);
        replies.onOrderSubmitted(recovered);
        assertThat(current()).isEqualTo(advanced);
    }

    @Test
    void exhaustedTimeoutCancelsAppliedOrderAndLateSuccessCannotAdvanceSaga() {
        when(orders.findBySourceAnyTenant(OrderSourceType.QUOTE, "q-7", 0)).thenReturn(Optional.of(submitted));
        properties.setMaxRetries(0);
        clock.advance(properties.deadlineFor(Q2rSagaStep.SUBMIT_ORDER).plusSeconds(1));
        sweeper.sweepDueDeadlines();
        assertThat(current().state()).isEqualTo(SagaState.COMPENSATING);

        when(orders.updateWithOptimisticLock(any(), anyLong())).thenAnswer(invocation -> invocation.getArgument(0));
        var cancel = record(2, KafkaTopics.ORDER_COMMAND_CANCEL);
        commands.onCancelOrder(cancel);
        commands.onCancelOrder(cancel);
        verify(orders).updateWithOptimisticLock(argThat(order -> order.state() == OrderState.CANCELLED
                && order.id().equals(submitted.id())), eq(submitted.version()));
        verify(orders).cancelPendingLines(submitted.id(), clock.instant());
        verify(orders).insertCancellationFenceIfAbsent(argThat(fence -> fence.sourceId().equals("q-7")));
        assertThat(events).hasSize(4);

        replies.onOrderSubmitted(record(1, KafkaTopics.ORDER_SUBMITTED));
        assertThat(current().state()).isEqualTo(SagaState.COMPENSATING);
        var acknowledgement = record(3, KafkaTopics.ORDER_CANCELLED);
        replies.onOrderCancelled(acknowledgement);
        var terminal = current();
        assertThat(terminal.state()).isEqualTo(SagaState.COMPENSATED);
        assertThat(terminal.compensatedSteps()).containsExactly(Q2rSagaStep.SUBMIT_ORDER);
        replies.onOrderCancelled(acknowledgement);
        replies.onOrderSubmitted(record(1, KafkaTopics.ORDER_SUBMITTED));
        assertThat(current()).isEqualTo(terminal);
        assertThat(events).hasSize(4);
    }

    private SagaInstance current() {
        return sagas.findById(saga.id()).orElseThrow();
    }

    private ConsumerRecord<String, String> record(int index, String topic) {
        var event = events.get(index);
        assertThat(event.getTopic()).isEqualTo(topic);
        return new ConsumerRecord<>(topic, 0, index, event.getAggregateId(), event.getPayload());
    }
}
