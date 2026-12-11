package com.opencrm.order.fulfillment;

import com.opencrm.order.domain.OrderLineState;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence abstraction for per-line fulfillment orchestration in the {@code orders} schema (DRG-466). */
public interface FulfillmentRepository {

    Optional<OrderLineSummary> findOrderLine(UUID orderId, UUID orderLineId);

    boolean insertIfAbsent(FulfillmentRequest request);

    Optional<FulfillmentRequest> findById(UUID id);

    Optional<FulfillmentRequest> findByTenantAndLine(String tenantId, UUID orderLineId);

    FulfillmentRequest updateWithOptimisticLock(FulfillmentRequest request, long expectedVersion);

    void appendStepLog(FulfillmentStepLogEntry entry);

    List<FulfillmentStepLogEntry> findStepLog(UUID fulfillmentRequestId);

    void updateOrderLineState(UUID orderLineId, OrderLineState newState, Instant updatedAt);

    void stampOrderLinePnr(UUID orderLineId, Instant pnrCrossedAt, FulfillmentStep pnrStep, Instant updatedAt);

    record OrderLineSummary(
            UUID id,
            UUID orderId,
            String tenantId,
            OrderLineState state,
            Instant pnrCrossedAt,
            String pnrStep
    ) {
    }
}
