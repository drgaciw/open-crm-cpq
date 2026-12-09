package com.opencrm.order.service;

import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.dto.CancelOrderCommand;
import com.opencrm.common.event.dto.OrderCancellationRejectedEvent;
import com.opencrm.common.event.dto.OrderCancelledEvent;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderCancellationFence;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional compensation command handler for {@code CancelOrder} (DRG-464 Q2(b), ADR-026, ADR-027 D-01).
 *
 * <p>Claims {@code KafkaInbox.claimKey("CancelOrder", commandId)}:
 * <ul>
 *   <li>Cancels {@code SUBMITTED}/{@code ON_HOLD} orders (and their {@code PENDING} lines) to {@code CANCELLED} and
 *       emits {@code OrderCancelled} v1 in the same DB transaction.</li>
 *   <li>Succeeds idempotently (emitting {@code OrderCancelled}) when no order was ever created (timed-out forward step
 *       that never took effect) or when the order is already {@code CANCELLED}.</li>
 *   <li>Rejects with {@code OrderCancellationRejected} v1 when the order is already {@code FULFILLED} or belongs to
 *       another tenant, without mutating or leaking the order.</li>
 * </ul>
 */
@Slf4j
public class CancelOrderCommandHandler {

    public static final String INBOX_NAMESPACE = "CancelOrder";

    private final OrderRepository orderRepository;
    private final SagaInboxClaimer inboxClaimer;
    private final OrderEventPublisher eventPublisher;
    private final Clock clock;

    public CancelOrderCommandHandler(
            OrderRepository orderRepository,
            SagaInboxClaimer inboxClaimer,
            OrderEventPublisher eventPublisher,
            Clock clock) {
        this.orderRepository = orderRepository;
        this.inboxClaimer = inboxClaimer;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    public enum Outcome {
        CANCELLED,
        CANCELLED_NO_OP,
        ALREADY_CANCELLED,
        DUPLICATE,
        REJECTED
    }

    public record Result(Outcome outcome, Order order, String rejectionCode) {
        public static Result of(Outcome outcome, Order order) {
            return new Result(outcome, order, null);
        }

        public static Result rejected(String code) {
            return new Result(Outcome.REJECTED, null, code);
        }
    }

    @Transactional
    public Result handle(CancelOrderCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        String commandId = trimToNull(command.commandId());
        String orderIdRaw = trimToNull(command.orderId());
        String quoteId = trimToNull(command.quoteId());
        String tenantId = trimToNull(command.tenantId());
        String reason = trimToNull(command.reason());

        if (commandId == null || (orderIdRaw == null && quoteId == null)) {
            return reject(command, tenantId, null, quoteId, "INVALID_COMMAND",
                    "CancelOrder requires non-blank commandId and either orderId or quoteId", false, now);
        }

        String correlationId = quoteId != null ? quoteId : orderIdRaw;
        try (EventCorrelation.Scope ignored = EventCorrelation.begin(correlationId, commandId)) {
            if (!inboxClaimer.claimKey(INBOX_NAMESPACE, commandId)) {
                log.info("Duplicate CancelOrder commandId={} orderId={} quoteId={}; skipping",
                        commandId, orderIdRaw, quoteId);
                return Result.of(Outcome.DUPLICATE, null);
            }

            if (quoteId != null) {
                orderRepository.lockSourceKey(OrderSourceType.QUOTE, quoteId, 0);
            }

            Optional<Order> existingOpt;
            if (orderIdRaw != null) {
                UUID orderUuid;
                try {
                    orderUuid = UUID.fromString(orderIdRaw);
                } catch (IllegalArgumentException e) {
                    return reject(command, tenantId, null, quoteId, "INVALID_ORDER_ID",
                            "CancelOrder orderId is not a valid UUID", false, now);
                }
                existingOpt = orderRepository.findById(orderUuid);
                if (existingOpt.isPresent() && quoteId == null) {
                    Order found = existingOpt.get();
                    orderRepository.lockSourceKey(found.sourceType(), found.sourceId(), found.sourceAmendmentNo());
                    existingOpt = orderRepository.findById(orderUuid);
                }
            } else {
                existingOpt = orderRepository.findBySourceAnyTenant(OrderSourceType.QUOTE, quoteId, 0);
            }

            if (existingOpt.isEmpty()) {
                String effectiveReason = reason != null ? reason : "No order created; idempotent cancellation no-op";
                if (quoteId != null) {
                    Optional<OrderCancellationFence> existingFence =
                            orderRepository.findCancellationFence(OrderSourceType.QUOTE, quoteId, 0);
                    if (existingFence.isPresent() && !Objects.equals(existingFence.get().tenantId(), tenantId)) {
                        log.warn("Cross-tenant CancelOrder rejected by cancellation fence for commandId={} quoteId={}",
                                commandId, quoteId);
                        return reject(command, tenantId, null, quoteId, "TENANT_MISMATCH",
                                "Order cancellation fence belongs to another tenant", false, now);
                    }
                    if (existingFence.isEmpty()) {
                        orderRepository.insertCancellationFenceIfAbsent(new OrderCancellationFence(
                                OrderSourceType.QUOTE,
                                quoteId,
                                0,
                                tenantId,
                                commandId,
                                trimToNull(command.sagaId()),
                                effectiveReason,
                                now));
                    }
                }
                eventPublisher.publishOrderCancelled(new OrderCancelledEvent(
                        commandId,
                        trimToNull(command.sagaId()),
                        trimToNull(command.stepId()),
                        command.attempt(),
                        tenantId,
                        null,
                        quoteId,
                        OrderState.CANCELLED.name(),
                        effectiveReason,
                        now));
                log.info("CancelOrder idempotent no-op with cancellation fence: no order found for orderId={} quoteId={}",
                        orderIdRaw, quoteId);
                return Result.of(Outcome.CANCELLED_NO_OP, null);
            }

            Order existing = existingOpt.get();
            if (!Objects.equals(existing.tenantId(), tenantId)) {
                log.warn("Cross-tenant CancelOrder rejected for commandId={} quoteId={}", commandId, quoteId);
                return reject(command, tenantId, null, quoteId, "TENANT_MISMATCH",
                        "Order belongs to another tenant", false, now);
            }

            if (existing.state() == OrderState.CANCELLED) {
                orderRepository.insertCancellationFenceIfAbsent(new OrderCancellationFence(
                        existing.sourceType(),
                        existing.sourceId(),
                        existing.sourceAmendmentNo(),
                        existing.tenantId(),
                        commandId,
                        trimToNull(command.sagaId()),
                        existing.cancelReason() != null ? existing.cancelReason() : reason,
                        existing.cancelledAt() != null ? existing.cancelledAt() : now));
                eventPublisher.publishOrderCancelled(new OrderCancelledEvent(
                        commandId,
                        trimToNull(command.sagaId()),
                        trimToNull(command.stepId()),
                        command.attempt(),
                        existing.tenantId(),
                        existing.id().toString(),
                        existing.sourceId(),
                        OrderState.CANCELLED.name(),
                        existing.cancelReason() != null ? existing.cancelReason() : reason,
                        existing.cancelledAt() != null ? existing.cancelledAt() : now));
                return Result.of(Outcome.ALREADY_CANCELLED, existing);
            }

            if (existing.state() == OrderState.FULFILLED) {
                return reject(command, existing.tenantId(), existing.id().toString(), existing.sourceId(),
                        "ORDER_ALREADY_FULFILLED", "Cannot cancel an order that is already FULFILLED", false, now);
            }

            Order cancelled = new Order(
                    existing.id(),
                    existing.tenantId(),
                    existing.sourceType(),
                    existing.sourceId(),
                    existing.sourceAmendmentNo(),
                    existing.customerId(),
                    existing.currencyCode(),
                    existing.totalAmount(),
                    OrderState.CANCELLED,
                    null,
                    null,
                    existing.version(),
                    existing.createdAt(),
                    now,
                    now,
                    reason);
            Order saved = orderRepository.updateWithOptimisticLock(cancelled, existing.version());
            orderRepository.cancelPendingLines(saved.id(), now);
            orderRepository.insertCancellationFenceIfAbsent(new OrderCancellationFence(
                    saved.sourceType(),
                    saved.sourceId(),
                    saved.sourceAmendmentNo(),
                    saved.tenantId(),
                    commandId,
                    trimToNull(command.sagaId()),
                    reason,
                    now));

            eventPublisher.publishOrderCancelled(new OrderCancelledEvent(
                    commandId,
                    trimToNull(command.sagaId()),
                    trimToNull(command.stepId()),
                    command.attempt(),
                    saved.tenantId(),
                    saved.id().toString(),
                    saved.sourceId(),
                    saved.state().name(),
                    reason,
                    now));
            log.info("Cancelled order {} (quoteId={})", saved.id(), saved.sourceId());
            return Result.of(Outcome.CANCELLED, saved);
        }
    }

    private Result reject(
            CancelOrderCommand command,
            String tenantId,
            String orderId,
            String quoteId,
            String reasonCode,
            String reasonMessage,
            boolean retryable,
            Instant now) {
        eventPublisher.publishOrderCancellationRejected(new OrderCancellationRejectedEvent(
                trimToNull(command.commandId()),
                trimToNull(command.sagaId()),
                trimToNull(command.stepId()),
                command.attempt(),
                tenantId,
                orderId,
                quoteId,
                reasonCode,
                reasonMessage,
                retryable,
                now));
        return Result.rejected(reasonCode);
    }

    private static String trimToNull(String value) {
        return value != null && !value.isBlank() ? value.trim() : null;
    }
}
