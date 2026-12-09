package com.opencrm.order.service;

import com.opencrm.common.event.EventCorrelation;
import com.opencrm.common.event.dto.OrderSubmissionRejectedEvent;
import com.opencrm.common.event.dto.OrderSubmittedEvent;
import com.opencrm.common.event.dto.SubmitOrderCommand;
import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderCancellationFence;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.event.OrderEventPublisher;
import com.opencrm.order.persistence.OrderRepository;
import com.opencrm.order.saga.port.SagaInboxClaimer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional command handler for {@code SubmitOrder} (DRG-464 / BC-08-01 / ADR-024 D-04 &amp; D-06 / ADR-026 D-03).
 *
 * <p>Claims {@code KafkaInbox.claimKey("SubmitOrder", commandId)} and enforces business-key idempotency on
 * {@code (QUOTE, quoteId, 0)} via {@code orders.orders} {@code uq_orders_source}:
 * <ul>
 *   <li>Valid non-empty {@code lineItems}: persists {@code Order} ({@code SUBMITTED}) + 1:1 {@code OrderLine}s
 *       ({@code PENDING}) and writes {@code OrderSubmitted} v1 to {@code orders.outbox_events} in ONE transaction.</li>
 *   <li>Null or empty {@code lineItems} (ADR-024 D-04): persists {@code Order} in {@code ON_HOLD}
 *       ({@code MISSING_SOURCE_DATA}, {@code preHoldState = SUBMITTED}), zero {@code order_lines}, and zero
 *       {@code OrderSubmitted} outbox event.</li>
 *   <li>Repair delivery with non-empty {@code lineItems} for an existing {@code ON_HOLD} ({@code MISSING_SOURCE_DATA})
 *       order in the same tenant: populates 1:1 {@code OrderLine}s, releases hold to {@code SUBMITTED}, and emits the
 *       single {@code OrderSubmitted} v1 outbox event in the same transaction.</li>
 *   <li>Duplicate/replayed {@code SubmitOrder}: zero duplicate {@code orders}/{@code order_lines} and zero duplicate
 *       {@code OrderSubmitted} outbox rows.</li>
 *   <li>Invalid command or cross-tenant mismatch: emits {@code OrderSubmissionRejected} v1 echoing
 *       {@code commandId}, {@code sagaId}, {@code stepId}, {@code attempt} without mutating or leaking any order.</li>
 * </ul>
 */
@Slf4j
public class SubmitOrderCommandHandler {

    public static final String INBOX_NAMESPACE = "SubmitOrder";

    private final OrderRepository orderRepository;
    private final SagaInboxClaimer inboxClaimer;
    private final OrderEventPublisher eventPublisher;
    private final Clock clock;

    public SubmitOrderCommandHandler(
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
        SUBMITTED,
        HELD_MISSING_SOURCE_DATA,
        HOLD_RELEASED_AND_SUBMITTED,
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
    public Result handle(SubmitOrderCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant now = clock.instant();
        String commandId = trimToNull(command.commandId());
        String quoteId = trimToNull(command.quoteId());
        String tenantId = trimToNull(command.tenantId());

        if (commandId == null || quoteId == null) {
            return reject(command, tenantId, quoteId, "INVALID_COMMAND",
                    "SubmitOrder requires non-blank commandId and quoteId", false, now);
        }

        String correlationId = quoteId;
        try (EventCorrelation.Scope ignored = EventCorrelation.begin(correlationId, commandId)) {
            if (!inboxClaimer.claimKey(INBOX_NAMESPACE, commandId)) {
                log.info("Duplicate SubmitOrder commandId={} quoteId={}; skipping", commandId, quoteId);
                Optional<Order> existing = orderRepository.findBySource(tenantId, OrderSourceType.QUOTE, quoteId, 0);
                return Result.of(Outcome.DUPLICATE, existing.orElse(null));
            }

            if (hasInvalidLineItem(command.lineItems())) {
                return reject(command, tenantId, quoteId, "INVALID_LINE_ITEM",
                        "SubmitOrder contains a null line item or negative quantity", false, now);
            }

            orderRepository.lockSourceKey(OrderSourceType.QUOTE, quoteId, 0);

            Optional<OrderCancellationFence> fenceOpt =
                    orderRepository.findCancellationFence(OrderSourceType.QUOTE, quoteId, 0);
            if (fenceOpt.isPresent()) {
                OrderCancellationFence fence = fenceOpt.get();
                if (!Objects.equals(fence.tenantId(), tenantId)) {
                    log.warn("Cross-tenant SubmitOrder rejected by cancellation fence for quoteId={} commandId={}",
                            quoteId, commandId);
                    return reject(command, tenantId, quoteId, "TENANT_MISMATCH",
                            "Order cancellation fence for source quote belongs to another tenant", false, now);
                }
                log.info("SubmitOrder rejected by cancellation fence for (QUOTE, {}, 0) commandId={}",
                        quoteId, commandId);
                return reject(command, tenantId, quoteId, "ORDER_CANCELLED_FENCE",
                        "Order for source quote was already cancelled", false, now);
            }

            Optional<Order> existingAnyTenant =
                    orderRepository.findBySourceAnyTenant(OrderSourceType.QUOTE, quoteId, 0);
            if (existingAnyTenant.isPresent()) {
                return handleExistingOrder(existingAnyTenant.get(), command, tenantId, quoteId, now);
            }

            if (command.deadline() != null && command.deadline().isBefore(now)) {
                log.info("Expired SubmitOrder rejected for quoteId={} commandId={} deadline={} now={}",
                        quoteId, commandId, command.deadline(), now);
                return reject(command, tenantId, quoteId, "COMMAND_EXPIRED",
                        "SubmitOrder command arrived after its step deadline", false, now);
            }

            UUID orderId = UUID.randomUUID();
            boolean hasLines = hasNonEmptyLineItems(command.lineItems());
            if (!hasLines) {
                Order held = new Order(
                        orderId,
                        tenantId,
                        OrderSourceType.QUOTE,
                        quoteId,
                        0,
                        trimToNull(command.customerId()),
                        trimToNull(command.currencyCode()),
                        command.totalAmount(),
                        OrderState.ON_HOLD,
                        OrderHoldReason.MISSING_SOURCE_DATA,
                        OrderState.SUBMITTED,
                        0L,
                        now,
                        now,
                        null,
                        null);
                if (!orderRepository.insertIfAbsent(held)) {
                    return handleConcurrentInsert(command, tenantId, quoteId, now);
                }
                log.info("Created ON_HOLD order {} for quoteId={} (MISSING_SOURCE_DATA; ADR-024 D-04)",
                        orderId, quoteId);
                return Result.of(Outcome.HELD_MISSING_SOURCE_DATA, held);
            }

            Order submitted = new Order(
                    orderId,
                    tenantId,
                    OrderSourceType.QUOTE,
                    quoteId,
                    0,
                    trimToNull(command.customerId()),
                    trimToNull(command.currencyCode()),
                    command.totalAmount(),
                    OrderState.SUBMITTED,
                    null,
                    null,
                    0L,
                    now,
                    now,
                    null,
                    null);
            if (!orderRepository.insertIfAbsent(submitted)) {
                return handleConcurrentInsert(command, tenantId, quoteId, now);
            }

            List<OrderLine> lines = buildOrderLines(orderId, tenantId, command.lineItems(), now);
            orderRepository.insertLines(lines);
            eventPublisher.publishOrderSubmitted(toSubmittedEvent(command, submitted, lines.size(), now));
            log.info("Submitted order {} for quoteId={} with {} lines", orderId, quoteId, lines.size());
            return Result.of(Outcome.SUBMITTED, submitted);
        }
    }

    private Result repairHeldOrder(Order existing, SubmitOrderCommand command, Instant now) {
        List<OrderLine> lines = buildOrderLines(existing.id(), existing.tenantId(), command.lineItems(), now);
        orderRepository.insertLines(lines);
        Order released = new Order(
                existing.id(),
                existing.tenantId(),
                existing.sourceType(),
                existing.sourceId(),
                existing.sourceAmendmentNo(),
                firstNonBlank(command.customerId(), existing.customerId()),
                firstNonBlank(command.currencyCode(), existing.currencyCode()),
                command.totalAmount() != null ? command.totalAmount() : existing.totalAmount(),
                OrderState.SUBMITTED,
                null,
                null,
                existing.version(),
                existing.createdAt(),
                now,
                null,
                null);
        Order saved = orderRepository.updateWithOptimisticLock(released, existing.version());
        eventPublisher.publishOrderSubmitted(toSubmittedEvent(command, saved, lines.size(), now));
        log.info("Released ON_HOLD order {} for quoteId={} to SUBMITTED with {} lines",
                saved.id(), saved.sourceId(), lines.size());
        return Result.of(Outcome.HOLD_RELEASED_AND_SUBMITTED, saved);
    }

    private Result handleExistingOrder(
            Order existing, SubmitOrderCommand command, String tenantId, String quoteId, Instant now) {
        String commandId = trimToNull(command.commandId());
        if (!Objects.equals(existing.tenantId(), tenantId)) {
            log.warn("Cross-tenant SubmitOrder rejected for quoteId={} commandId={}", quoteId, commandId);
            return reject(command, tenantId, quoteId, "TENANT_MISMATCH",
                    "Order for source quote belongs to another tenant", false, now);
        }
        if (existing.state() == OrderState.CANCELLED) {
            log.info("SubmitOrder rejected for already-CANCELLED order {} quoteId={} commandId={}",
                    existing.id(), quoteId, commandId);
            return reject(command, tenantId, quoteId, "ORDER_CANCELLED_FENCE",
                    "Order for source quote was already cancelled", false, now);
        }
        if (existing.state() == OrderState.ON_HOLD
                && existing.holdReason() == OrderHoldReason.MISSING_SOURCE_DATA
                && hasNonEmptyLineItems(command.lineItems())) {
            return repairHeldOrder(existing, command, now);
        }
        if (existing.state() == OrderState.ON_HOLD || existing.state() == OrderState.NEEDS_ATTENTION) {
            log.info("Order already {} for (QUOTE, {}, 0) id={}; ignoring duplicate SubmitOrder without reply",
                    existing.state(), quoteId, existing.id());
            return Result.of(Outcome.DUPLICATE, existing);
        }
        // DRG-1018: preserve business-key idempotency (zero duplicate Order/OrderLine rows) while emitting a
        // correlated OrderSubmitted reply for this new retry attempt so timed-out saga retries recover cleanly.
        int lineCount = orderRepository.findLinesByOrderId(existing.id()).size();
        eventPublisher.publishOrderSubmitted(toSubmittedEvent(command, existing, lineCount, now));
        log.info("Order already exists for (QUOTE, {}, 0) id={} state={}; published correlated OrderSubmitted for commandId={} attempt={}",
                quoteId, existing.id(), existing.state(), commandId, command.attempt());
        return Result.of(Outcome.DUPLICATE, existing);
    }

    private Result handleConcurrentInsert(SubmitOrderCommand command, String tenantId, String quoteId, Instant now) {
        Optional<Order> existingOpt = orderRepository.findBySourceAnyTenant(OrderSourceType.QUOTE, quoteId, 0);
        if (existingOpt.isPresent()) {
            return handleExistingOrder(existingOpt.get(), command, tenantId, quoteId, now);
        }
        return Result.of(Outcome.DUPLICATE, null);
    }

    private Result reject(
            SubmitOrderCommand command,
            String tenantId,
            String quoteId,
            String reasonCode,
            String reasonMessage,
            boolean retryable,
            Instant now) {
        eventPublisher.publishOrderSubmissionRejected(new OrderSubmissionRejectedEvent(
                trimToNull(command.commandId()),
                trimToNull(command.sagaId()),
                trimToNull(command.stepId()),
                command.attempt(),
                tenantId,
                quoteId,
                null,
                reasonCode,
                reasonMessage,
                retryable,
                now));
        return Result.rejected(reasonCode);
    }

    private static List<OrderLine> buildOrderLines(
            UUID orderId, String tenantId, List<SubmitOrderCommand.OrderLineInput> inputs, Instant now) {
        List<OrderLine> lines = new ArrayList<>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            SubmitOrderCommand.OrderLineInput input = inputs.get(i);
            lines.add(new OrderLine(
                    UUID.randomUUID(),
                    orderId,
                    tenantId,
                    i + 1,
                    trimToNull(input.sourceLineUuid()),
                    trimToNull(input.productExternalId()),
                    trimToNull(input.productName()),
                    input.quantity() != null ? input.quantity() : 1,
                    input.unitPrice(),
                    input.netAmount(),
                    OrderLineState.PENDING,
                    0L,
                    now,
                    now));
        }
        return lines;
    }

    private static OrderSubmittedEvent toSubmittedEvent(
            SubmitOrderCommand command, Order order, int lineCount, Instant now) {
        return new OrderSubmittedEvent(
                trimToNull(command.commandId()),
                trimToNull(command.sagaId()),
                trimToNull(command.stepId()),
                command.attempt(),
                order.tenantId(),
                order.id().toString(),
                order.sourceType().name(),
                order.sourceId(),
                order.sourceAmendmentNo(),
                order.customerId(),
                order.currencyCode(),
                order.totalAmount(),
                order.state().name(),
                lineCount,
                now);
    }

    private static boolean hasNonEmptyLineItems(List<SubmitOrderCommand.OrderLineInput> items) {
        return items != null && !items.isEmpty();
    }

    private static boolean hasInvalidLineItem(List<SubmitOrderCommand.OrderLineInput> items) {
        if (items == null) {
            return false;
        }
        for (SubmitOrderCommand.OrderLineInput item : items) {
            if (item == null || (item.quantity() != null && item.quantity() < 0)) {
                return true;
            }
        }
        return false;
    }

    private static String firstNonBlank(String preferred, String fallback) {
        String p = trimToNull(preferred);
        return p != null ? p : fallback;
    }

    private static String trimToNull(String value) {
        return value != null && !value.isBlank() ? value.trim() : null;
    }
}
