package com.opencrm.order.saga;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.opencrm.common.event.EventActorResolver;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.OutboxEvent;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.OutboxEventRepository;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.event.OrderCommandKafkaListener;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.config.SagaProperties;
import com.opencrm.order.saga.engine.QuoteAcceptedSagaListener;
import com.opencrm.order.saga.engine.QuoteToRevenueSagaEngine;
import com.opencrm.order.saga.port.DefaultContractRequirementPolicy;
import com.opencrm.order.saga.port.OutboxSagaCommandPort;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import com.opencrm.order.saga.support.InMemorySagaRepository;
import com.opencrm.order.saga.support.MutableClock;
import com.opencrm.order.service.CancelOrderCommandHandler;
import com.opencrm.order.service.SubmitOrderCommandHandler;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderFinancialReplayTest {
    @Test
    void duplicateAcceptanceAndCommandCreateOneOrderAtTheFirstMonthlyAmount() throws Exception {
        var mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var fixture = Path.of("../../contracts/scenarios/accepted-quote-financial.json");
        var accepted = mapper.readTree(fixture.toFile()).required("quoteAccepted");
        String key = accepted.required("quoteId").asText();
        var orders = mock(OrderRepository.class);
        var outbox = mock(OutboxEventRepository.class);
        var events = new ArrayList<OutboxEvent>();
        when(outbox.save(any(OutboxEvent.class))).thenAnswer(call -> {
            OutboxEvent event = call.getArgument(0);
            events.add(event);
            return event;
        });
        var claims = new HashSet<String>();
        SagaInboxClaimer inbox = (namespace, id) -> claims.add(namespace + "::" + id);
        var clock = new MutableClock(Instant.parse("2026-12-01T12:00:00Z"));
        ObjectProvider<EventActorResolver> actors = mock();
        var publisher = new OutboxEventPublisher(outbox, mapper, actors);
        var engine = new QuoteToRevenueSagaEngine(new InMemorySagaRepository(), inbox,
                new OutboxSagaCommandPort(publisher, mapper), new DefaultContractRequirementPolicy(),
                new SagaProperties(), mapper, clock);
        var listener = new QuoteAcceptedSagaListener(mapper, engine);
        // A second delivery with distinct Kafka coordinates must hit the quote business key.
        for (long offset : List.of(1L, 2L)) {
            listener.onQuoteAccepted(new ConsumerRecord<>(KafkaTopics.QUOTE_STATUS_ACCEPTED, 0, offset,
                    key, accepted.toString()));
        }
        assertThat(events).hasSize(1);
        var command = events.getFirst();
        assertThat(command.getTopic()).isEqualTo(KafkaTopics.ORDER_COMMAND_SUBMIT);
        var orderEvents = new OrderEventPublisher(publisher);
        var commands = new OrderCommandKafkaListener(mapper,
                new SubmitOrderCommandHandler(orders, inbox, orderEvents, clock),
                new CancelOrderCommandHandler(orders, inbox, orderEvents, clock));
        when(orders.insertIfAbsent(any())).thenReturn(true);
        for (long offset : List.of(3L, 4L)) {
            commands.onSubmitOrder(new ConsumerRecord<>(command.getTopic(), 0, offset,
                    command.getAggregateId(), command.getPayload()));
        }
        var inserted = ArgumentCaptor.forClass(Order.class);
        verify(orders).insertIfAbsent(inserted.capture());
        var order = inserted.getValue();
        assertThat(order.state()).isEqualTo(OrderState.SUBMITTED);
        assertThat(order.sourceId()).isEqualTo(key);
        assertThat(order.currencyCode()).isEqualTo("EUR");
        assertThat(order.totalAmount()).isEqualByComparingTo("84.65");
        ArgumentCaptor<List<OrderLine>> lines = ArgumentCaptor.captor();
        verify(orders).insertLines(lines.capture());
        assertThat(lines.getValue()).extracting(OrderLine::sourceLineUuid).containsExactly(
                accepted.at("/lineItems/0/lineUuid").asText(), accepted.at("/lineItems/1/lineUuid").asText());
        assertThat(lines.getValue().stream().map(OrderLine::netAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(order.totalAmount());
        assertThat(events).extracting(OutboxEvent::getTopic)
                .containsExactly(KafkaTopics.ORDER_COMMAND_SUBMIT, KafkaTopics.ORDER_SUBMITTED);
        var reply = mapper.readValue(events.getLast().getPayload(), OrderSubmittedEvent.class);
        assertThat(reply.sourceId()).isEqualTo(key);
        assertThat(reply.totalAmount()).isEqualByComparingTo(order.totalAmount());
        assertThat(reply.lineCount()).isEqualTo(2);
    }
}
