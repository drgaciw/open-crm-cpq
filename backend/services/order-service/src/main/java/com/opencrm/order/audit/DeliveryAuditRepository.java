package com.opencrm.order.audit;

import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderState;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Append-only persistence port for {@code orders.delivery_audit_entries} and order fulfillment evaluation (DRG-468). */
public interface DeliveryAuditRepository {

    void append(DeliveryAuditEntry entry);

    List<DeliveryAuditEntry> findByOrderId(String tenantId, UUID orderId);

    Optional<OrderHeaderSnapshot> findOrderHeader(UUID orderId);

    List<OrderLineState> findLineStates(UUID orderId);

    boolean markOrderFulfilled(UUID orderId, long expectedVersion, Instant fulfilledAt);

    record OrderHeaderSnapshot(
            UUID id,
            String tenantId,
            OrderState state,
            long version,
            Instant fulfilledAt
    ) {
    }
}
