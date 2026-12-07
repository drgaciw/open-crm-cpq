package com.opencrm.order.saga.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.EventHeaders;
import com.opencrm.common.event.KafkaInbox;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.QuoteAcceptedEvent;
import com.opencrm.order.saga.model.SagaInstance;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code cpq.quote.status.accepted} to start Quote-to-Revenue sagas (ADR-025 D-02/D-04).
 *
 * <p>Strictly gated by {@code opencrm.saga.enabled=true} (G03, default {@code false}) so no consumer attaches
 * until the flag is explicitly enabled and the ADR-025 D-07 outbox-relay prerequisite holds.
 */
@Component
@ConditionalOnProperty(prefix = "opencrm.saga", name = "enabled", havingValue = "true")
@Slf4j
public class QuoteAcceptedSagaListener {

    private final ObjectMapper objectMapper;
    private final QuoteToRevenueSagaEngine engine;

    public QuoteAcceptedSagaListener(ObjectMapper objectMapper, QuoteToRevenueSagaEngine engine) {
        this.objectMapper = objectMapper;
        this.engine = engine;
    }

    @KafkaListener(
            topics = KafkaTopics.QUOTE_STATUS_ACCEPTED,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}"
    )
    public void onQuoteAccepted(ConsumerRecord<String, String> record) {
        String eventId = KafkaInbox.eventIdOf(record);
        String causationId = EventHeaders.value(record, EventHeaders.EVENT_ID);
        if (causationId == null || causationId.isBlank()) {
            causationId = eventId;
        }
        QuoteAcceptedEvent event = parse(record.value());
        SagaInstance saga = engine.startFromQuoteAccepted(event, eventId, causationId);
        log.info("Handled QuoteAccepted eventId={} quoteId={} sagaId={} state={}",
                eventId, event.getQuoteId(), saga.id(), saga.state());
    }

    private QuoteAcceptedEvent parse(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new NonRetryableEventException("Blank QuoteAcceptedEvent payload");
        }
        try {
            QuoteAcceptedEvent event = objectMapper.readValue(payload, QuoteAcceptedEvent.class);
            if (event == null || event.getQuoteId() == null || event.getQuoteId().isBlank()) {
                throw new NonRetryableEventException("QuoteAcceptedEvent lacks quoteId: " + payload);
            }
            return event;
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Unreadable QuoteAcceptedEvent payload", e);
        }
    }
}
