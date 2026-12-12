package com.opencrm.order.change;

import com.opencrm.order.audit.DeliveryAuditService;
import com.opencrm.order.audit.DeliveryMilestone;
import com.opencrm.order.audit.OrderNotFoundException;
import com.opencrm.order.change.ChangeOrderRepository.OrderHeaderRecord;
import com.opencrm.order.change.ChangeOrderRepository.OrderLineRecord;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderState;
import com.opencrm.order.fulfillment.FulfillmentOrchestratorService;
import com.opencrm.order.fulfillment.FulfillmentRepository;
import com.opencrm.order.fulfillment.FulfillmentRequest;
import com.opencrm.order.fulfillment.FulfillmentSagaState;
import com.opencrm.order.fulfillment.FulfillmentTenantMismatchException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * PNR-gated pre-PNR in-flight line revisions/cancellations and post-PNR linked change order creation
 * (DRG-467 / BC-08-04 / ADR-024 D-07 &amp; ADR-027 D-02).
 *
 * <ul>
 *   <li>Pre-PNR: permits in-flight line revision or cancellation (triggering reverse-order compensation when an
 *       active fulfillment request is running) and appends {@link DeliveryMilestone#IN_FLIGHT_REVISED}.</li>
 *   <li>Post-PNR: refuses any in-flight mutation with {@link PnrCrossedException} (HTTP {@code 409 PNR_CROSSED});
 *       callers must submit a post-PNR change order via {@link #createChangeOrder}, which creates a new linked
 *       {@code Order} ({@code parent_order_id}, {@code change_action}) leaving historical delivered lines untouched.</li>
 * </ul>
 */
public class ChangeOrderService {

    private final ChangeOrderRepository changeOrderRepository;
    private final FulfillmentRepository fulfillmentRepository;
    private final FulfillmentOrchestratorService fulfillmentOrchestrator;
    private final DeliveryAuditService deliveryAuditService;
    private final Clock clock;

    public ChangeOrderService(
            ChangeOrderRepository changeOrderRepository,
            FulfillmentRepository fulfillmentRepository,
            FulfillmentOrchestratorService fulfillmentOrchestrator,
            DeliveryAuditService deliveryAuditService,
            Clock clock) {
        this.changeOrderRepository = Objects.requireNonNull(changeOrderRepository, "changeOrderRepository must not be null");
        this.fulfillmentRepository = Objects.requireNonNull(fulfillmentRepository, "fulfillmentRepository must not be null");
        this.fulfillmentOrchestrator = Objects.requireNonNull(fulfillmentOrchestrator, "fulfillmentOrchestrator must not be null");
        this.deliveryAuditService = Objects.requireNonNull(deliveryAuditService, "deliveryAuditService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public InFlightRevisionResult reviseOrCancelInFlightLine(InFlightLineRevisionRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        String tenantId = requireNonBlank(request.tenantId(), "tenantId");
        Objects.requireNonNull(request.orderId(), "orderId must not be null");
        Objects.requireNonNull(request.orderLineId(), "orderLineId must not be null");
        String reason = requireNonBlank(request.reason(), "reason");
        String actorId = requireNonBlank(request.actorId(), "actorId");

        OrderHeaderRecord order = changeOrderRepository.findOrderById(request.orderId())
                .orElseThrow(() -> new OrderNotFoundException(request.orderId()));
        if (order.tenantId() != null && !tenantId.equals(order.tenantId())) {
            throw new FulfillmentTenantMismatchException(request.orderId());
        }

        OrderLineRecord line = changeOrderRepository.findOrderLine(request.orderId(), request.orderLineId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "OrderLine " + request.orderLineId() + " not found on order " + request.orderId()));
        if (line.tenantId() != null && !tenantId.equals(line.tenantId())) {
            throw new FulfillmentTenantMismatchException(request.orderLineId());
        }

        Optional<FulfillmentRequest> activeFulfillment =
                fulfillmentRepository.findByTenantAndLine(tenantId, request.orderLineId());

        // Mandatory ADR-027 D-02 Point of No Return gate: refuse in-flight mutations once PNR is crossed.
        if (line.pnrCrossedAt() != null) {
            throw new PnrCrossedException(line.id(), line.pnrCrossedAt(), line.pnrStep());
        }
        if (activeFulfillment.isPresent() && activeFulfillment.get().pnrCrossed()) {
            FulfillmentRequest req = activeFulfillment.get();
            throw new PnrCrossedException(line.id(), req.pnrCrossedAt(),
                    req.currentStep() != null ? req.currentStep().name() : null);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        boolean compensationTriggered = false;
        OrderLineState resultingLineState = line.state();
        int resultingQuantity = line.quantity();

        if (request.cancel()) {
            if (activeFulfillment.isPresent() && activeFulfillment.get().lineState() == FulfillmentSagaState.RUNNING) {
                FulfillmentRequest req = activeFulfillment.get();
                FulfillmentRequest updated = fulfillmentOrchestrator.handleStepFailure(
                        tenantId, req.id(), req.currentStep(), false, "In-flight cancel: " + reason);
                compensationTriggered = true;
                resultingLineState = updated.lineState() == FulfillmentSagaState.COMPENSATED
                        ? OrderLineState.CANCELLED
                        : line.state();
            } else {
                changeOrderRepository.cancelInFlightLine(line.id(), now);
                resultingLineState = OrderLineState.CANCELLED;
            }
        } else {
            if (request.newQuantity() == null || request.newQuantity() < 1) {
                throw new IllegalArgumentException("newQuantity must be >= 1 for an in-flight revision");
            }
            BigDecimal unitPrice = request.newUnitPrice() != null ? request.newUnitPrice() : line.unitPrice();
            BigDecimal netAmount = unitPrice != null
                    ? unitPrice.multiply(BigDecimal.valueOf(request.newQuantity()))
                    : line.netAmount();
            changeOrderRepository.updateInFlightLineRevision(
                    line.id(), request.newQuantity(), unitPrice, netAmount, now);
            resultingQuantity = request.newQuantity();
        }

        String detail = request.cancel()
                ? "Cancelled pre-PNR line: " + reason
                : "Revised pre-PNR line qty=" + resultingQuantity + ": " + reason;
        deliveryAuditService.recordMilestone(
                tenantId,
                order.id(),
                line.id(),
                DeliveryMilestone.IN_FLIGHT_REVISED,
                actorId,
                detail
        );

        return new InFlightRevisionResult(
                order.id(),
                line.id(),
                request.cancel(),
                compensationTriggered,
                resultingLineState,
                resultingQuantity
        );
    }

    /**
     * Creates a new linked post-PNR change order ({@code parent_order_id = parentOrderId},
     * {@code change_action} in {@link ChangeOrderAction}) without mutating the original order's delivered lines
     * (ADR-024 D-07). Idempotent on {@code (tenantId, parent.sourceType, parent.sourceId, amendmentNo)}.
     */
    @Transactional(isolation = Isolation.SERIALIZABLE)
    public OrderHeaderRecord createChangeOrder(CreateChangeOrderRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        String tenantId = requireNonBlank(request.tenantId(), "tenantId");
        Objects.requireNonNull(request.parentOrderId(), "parentOrderId must not be null");
        Objects.requireNonNull(request.action(), "changeOrderAction must not be null");
        if (request.amendmentNo() < 1) {
            throw new IllegalArgumentException("amendmentNo must be >= 1 for a change order");
        }
        String reason = requireNonBlank(request.reason(), "reason");
        String actorId = requireNonBlank(request.actorId(), "actorId");
        if (request.lines() == null || request.lines().isEmpty()) {
            throw new IllegalArgumentException("Change order must contain at least one line");
        }

        OrderHeaderRecord parent = changeOrderRepository.findOrderById(request.parentOrderId())
                .orElseThrow(() -> new OrderNotFoundException(request.parentOrderId()));
        if (parent.tenantId() != null && !tenantId.equals(parent.tenantId())) {
            throw new FulfillmentTenantMismatchException(request.parentOrderId());
        }

        Optional<OrderHeaderRecord> existing = changeOrderRepository.findOrderBySource(
                tenantId, parent.sourceType(), parent.sourceId(), request.amendmentNo());
        if (existing.isPresent()) {
            return existing.get();
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UUID changeOrderId = UUID.randomUUID();
        List<OrderLine> newLines = new ArrayList<>(request.lines().size());
        BigDecimal total = BigDecimal.ZERO;
        int lineNo = 1;
        for (ChangeOrderLineInput input : request.lines()) {
            if (input.quantity() < 0) {
                throw new IllegalArgumentException("Change order line quantity must be >= 0");
            }
            BigDecimal unitPrice = input.unitPrice() != null ? input.unitPrice() : BigDecimal.ZERO;
            BigDecimal netAmount = input.netAmount() != null
                    ? input.netAmount()
                    : unitPrice.multiply(BigDecimal.valueOf(input.quantity()));
            total = total.add(netAmount);
            newLines.add(new OrderLine(
                    UUID.randomUUID(),
                    changeOrderId,
                    tenantId,
                    lineNo++,
                    input.sourceLineUuid(),
                    input.productExternalId(),
                    input.productName(),
                    input.quantity(),
                    unitPrice,
                    netAmount,
                    OrderLineState.PENDING,
                    0L,
                    now,
                    now
            ));
        }

        OrderHeaderRecord candidate = new OrderHeaderRecord(
                changeOrderId,
                tenantId,
                parent.sourceType(),
                parent.sourceId(),
                request.amendmentNo(),
                parent.customerId(),
                parent.currencyCode(),
                total,
                OrderState.SUBMITTED,
                parent.id(),
                request.action(),
                reason,
                0L,
                now,
                now
        );

        boolean inserted = changeOrderRepository.insertChangeOrderIfAbsent(candidate);
        if (!inserted) {
            return changeOrderRepository.findOrderBySource(
                            tenantId, parent.sourceType(), parent.sourceId(), request.amendmentNo())
                    .orElseThrow(() -> new IllegalStateException("Change order conflict but row could not be loaded"));
        }

        changeOrderRepository.insertChangeOrderLines(newLines);

        deliveryAuditService.recordMilestone(
                tenantId,
                candidate.id(),
                null,
                DeliveryMilestone.CHANGE_ORDER_CREATED,
                actorId,
                "parentOrderId=" + parent.id() + ",action=" + request.action().name() + ",reason=" + reason
        );

        return candidate;
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.strip();
    }

    public record InFlightLineRevisionRequest(
            String tenantId,
            UUID orderId,
            UUID orderLineId,
            boolean cancel,
            Integer newQuantity,
            BigDecimal newUnitPrice,
            String reason,
            String actorId
    ) {
    }

    public record InFlightRevisionResult(
            UUID orderId,
            UUID orderLineId,
            boolean cancelled,
            boolean compensationTriggered,
            OrderLineState resultingLineState,
            int resultingQuantity
    ) {
    }

    public record ChangeOrderLineInput(
            String sourceLineUuid,
            String productExternalId,
            String productName,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal netAmount
    ) {
    }

    public record CreateChangeOrderRequest(
            String tenantId,
            UUID parentOrderId,
            ChangeOrderAction action,
            int amendmentNo,
            String reason,
            String actorId,
            List<ChangeOrderLineInput> lines
    ) {
    }
}
