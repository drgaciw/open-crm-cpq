package com.opencrm.order.event;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Single transactional outbox emitter for all {@code order-service} domain/reply events (ADR-018 D9, ADR-026,
 * DRG-464 / BC-08-01).
 *
 * <p>Holds the sole {@link OutboxEventPublisher#publish} call site for each of {@code ORDER_SUBMITTED_V1},
 * {@code ORDER_SUBMISSION_REJECTED_V1}, {@code ORDER_CANCELLED_V1}, and {@code ORDER_CANCELLATION_REJECTED_V1}.
 * Runs with {@link Propagation#MANDATORY} so every outbox row commits atomically with the order state mutation.
 */
public class OrderEventPublisher {

    public static final String AGGREGATE_TYPE = "Order";

    private final OutboxEventPublisher outboxEventPublisher;

    public OrderEventPublisher(OutboxEventPublisher outboxEventPublisher) {
        this.outboxEventPublisher = outboxEventPublisher;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishOrderSubmitted(OrderSubmittedEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                aggregateId(event.orderId(), event.sourceId(), event.commandId()),
                EventContractRegistry.ORDER_SUBMITTED_V1,
                event);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishOrderSubmissionRejected(OrderSubmissionRejectedEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                aggregateId(event.orderId(), event.quoteId(), event.commandId()),
                EventContractRegistry.ORDER_SUBMISSION_REJECTED_V1,
                event);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishOrderCancelled(OrderCancelledEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                aggregateId(event.orderId(), event.quoteId(), event.commandId()),
                EventContractRegistry.ORDER_CANCELLED_V1,
                event);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void publishOrderCancellationRejected(OrderCancellationRejectedEvent event) {
        outboxEventPublisher.publish(
                AGGREGATE_TYPE,
                aggregateId(event.orderId(), event.quoteId(), event.commandId()),
                EventContractRegistry.ORDER_CANCELLATION_REJECTED_V1,
                event);
    }

    private static String aggregateId(String primary, String secondary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary;
        }
        if (secondary != null && !secondary.isBlank()) {
            return secondary;
        }
        return fallback != null && !fallback.isBlank() ? fallback : "unknown";
    }
}
