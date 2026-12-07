package com.opencrm.order.saga.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepReply;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Flag-gated Kafka reply listener feeding order command outcomes back into {@link QuoteToRevenueSagaEngine}
 * (DRG-464 Q2(b), ADR-025, ADR-026). Strictly gated behind {@code opencrm.saga.enabled=true} (G03, default
 * {@code false}).
 */
@Component
@ConditionalOnProperty(prefix = "opencrm.saga", name = "enabled", havingValue = "true")
@Slf4j
public class OrderReplySagaListener {

    private final ObjectMapper objectMapper;
    private final QuoteToRevenueSagaEngine engine;

    public OrderReplySagaListener(ObjectMapper objectMapper, QuoteToRevenueSagaEngine engine) {
        this.objectMapper = objectMapper;
        this.engine = engine;
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_SUBMITTED,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onOrderSubmitted(ConsumerRecord<String, String> record) {
        OrderSubmittedEvent event = parse(record.value(), OrderSubmittedEvent.class, "OrderSubmittedEvent");
        UUID sagaId = parseOptionalUuid(event.sagaId(), "sagaId");
        if (sagaId == null) {
            log.debug("Ignoring OrderSubmitted without sagaId (orderId={})", event.orderId());
            return;
        }
        engine.handleReply(SagaStepReply.succeeded(
                sagaId,
                event.tenantId(),
                Q2rSagaStep.SUBMIT_ORDER,
                SagaStepDirection.FORWARD,
                attemptOrOne(event.attempt()),
                parseOptionalUuid(event.commandId(), "commandId"),
                event.commandId()));
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_SUBMISSION_REJECTED,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onOrderSubmissionRejected(ConsumerRecord<String, String> record) {
        OrderSubmissionRejectedEvent event =
                parse(record.value(), OrderSubmissionRejectedEvent.class, "OrderSubmissionRejectedEvent");
        UUID sagaId = parseOptionalUuid(event.sagaId(), "sagaId");
        if (sagaId == null) {
            log.debug("Ignoring OrderSubmissionRejected without sagaId (quoteId={})", event.quoteId());
            return;
        }
        engine.handleReply(SagaStepReply.rejected(
                sagaId,
                event.tenantId(),
                Q2rSagaStep.SUBMIT_ORDER,
                SagaStepDirection.FORWARD,
                attemptOrOne(event.attempt()),
                parseOptionalUuid(event.commandId(), "commandId"),
                Boolean.TRUE.equals(event.retryable()),
                formatError(event.reasonCode(), event.reasonMessage()),
                event.commandId()));
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_CANCELLED,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onOrderCancelled(ConsumerRecord<String, String> record) {
        OrderCancelledEvent event = parse(record.value(), OrderCancelledEvent.class, "OrderCancelledEvent");
        UUID sagaId = parseOptionalUuid(event.sagaId(), "sagaId");
        if (sagaId == null) {
            log.debug("Ignoring OrderCancelled without sagaId (orderId={})", event.orderId());
            return;
        }
        engine.handleReply(SagaStepReply.succeeded(
                sagaId,
                event.tenantId(),
                Q2rSagaStep.SUBMIT_ORDER,
                SagaStepDirection.COMPENSATION,
                attemptOrOne(event.attempt()),
                parseOptionalUuid(event.commandId(), "commandId"),
                event.commandId()));
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_CANCELLATION_REJECTED,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onOrderCancellationRejected(ConsumerRecord<String, String> record) {
        OrderCancellationRejectedEvent event =
                parse(record.value(), OrderCancellationRejectedEvent.class, "OrderCancellationRejectedEvent");
        UUID sagaId = parseOptionalUuid(event.sagaId(), "sagaId");
        if (sagaId == null) {
            log.debug("Ignoring OrderCancellationRejected without sagaId (orderId={})", event.orderId());
            return;
        }
        engine.handleReply(SagaStepReply.rejected(
                sagaId,
                event.tenantId(),
                Q2rSagaStep.SUBMIT_ORDER,
                SagaStepDirection.COMPENSATION,
                attemptOrOne(event.attempt()),
                parseOptionalUuid(event.commandId(), "commandId"),
                Boolean.TRUE.equals(event.retryable()),
                formatError(event.reasonCode(), event.reasonMessage()),
                event.commandId()));
    }

    private <T> T parse(String payload, Class<T> type, String label) {
        if (payload == null || payload.isBlank()) {
            throw new NonRetryableEventException("Blank " + label + " payload");
        }
        try {
            T parsed = objectMapper.readValue(payload, type);
            if (parsed == null) {
                throw new NonRetryableEventException("Null " + label + " payload");
            }
            return parsed;
        } catch (JsonProcessingException e) {
            throw new NonRetryableEventException("Unreadable " + label + " payload", e);
        }
    }

    private static UUID parseOptionalUuid(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new NonRetryableEventException("Invalid UUID for " + field + ": " + raw, e);
        }
    }

    private static int attemptOrOne(Integer attempt) {
        return attempt != null && attempt >= 1 ? attempt : 1;
    }

    private static String formatError(String code, String message) {
        if (code != null && !code.isBlank() && message != null && !message.isBlank()) {
            return code + ": " + message;
        }
        if (message != null && !message.isBlank()) {
            return message;
        }
        return code;
    }
}
