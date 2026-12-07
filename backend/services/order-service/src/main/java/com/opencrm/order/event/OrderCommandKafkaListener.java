package com.opencrm.order.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.event.KafkaTopics;
import com.opencrm.common.event.NonRetryableEventException;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.service.CancelOrderCommandHandler;
import com.opencrm.order.service.SubmitOrderCommandHandler;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Flag-gated Kafka command listener for {@code order-service} (ADR-026, DRG-464 / BC-08-01).
 *
 * <p>Holds the sole {@code @KafkaListener} binding for {@code cpq.order.command.submit} and
 * {@code cpq.order.command.cancel}. Strictly gated behind {@code opencrm.saga.enabled=true} (G03, default
 * {@code false}).
 */
@Component
@ConditionalOnProperty(prefix = "opencrm.saga", name = "enabled", havingValue = "true")
@Slf4j
public class OrderCommandKafkaListener {

    private final ObjectMapper objectMapper;
    private final SubmitOrderCommandHandler submitHandler;
    private final CancelOrderCommandHandler cancelHandler;

    public OrderCommandKafkaListener(
            ObjectMapper objectMapper,
            SubmitOrderCommandHandler submitHandler,
            CancelOrderCommandHandler cancelHandler) {
        this.objectMapper = objectMapper;
        this.submitHandler = submitHandler;
        this.cancelHandler = cancelHandler;
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_COMMAND_SUBMIT,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onSubmitOrder(ConsumerRecord<String, String> record) {
        SubmitOrderCommand command = parse(record.value(), SubmitOrderCommand.class, "SubmitOrderCommand");
        SubmitOrderCommandHandler.Result result = submitHandler.handle(command);
        log.info("Handled SubmitOrder commandId={} quoteId={} outcome={}",
                command.commandId(), command.quoteId(), result.outcome());
    }

    @KafkaListener(
            topics = KafkaTopics.ORDER_COMMAND_CANCEL,
            groupId = "${opencrm.saga.consumer-group:order-service-q2r-saga}")
    public void onCancelOrder(ConsumerRecord<String, String> record) {
        CancelOrderCommand command = parse(record.value(), CancelOrderCommand.class, "CancelOrderCommand");
        CancelOrderCommandHandler.Result result = cancelHandler.handle(command);
        log.info("Handled CancelOrder commandId={} quoteId={} orderId={} outcome={}",
                command.commandId(), command.quoteId(), command.orderId(), result.outcome());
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
}
