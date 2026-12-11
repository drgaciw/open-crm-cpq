package com.opencrm.order.change;

import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for pre-PNR in-flight line revisions and post-PNR linked change orders (DRG-467). */
public interface ChangeOrderRepository {

    Optional<OrderHeaderRecord> findOrderById(UUID orderId);

    Optional<OrderHeaderRecord> findOrderBySource(
            String tenantId,
            OrderSourceType sourceType,
            String sourceId,
            int sourceAmendmentNo);

    Optional<OrderLineRecord> findOrderLine(UUID orderId, UUID orderLineId);

    boolean insertChangeOrderIfAbsent(OrderHeaderRecord changeOrder);

    void insertChangeOrderLines(List<OrderLine> lines);

    void updateInFlightLineRevision(
            UUID orderLineId,
            int newQuantity,
            BigDecimal newUnitPrice,
            BigDecimal newNetAmount,
            Instant updatedAt);

    void cancelInFlightLine(UUID orderLineId, Instant updatedAt);

    record OrderHeaderRecord(
            UUID id,
            String tenantId,
            OrderSourceType sourceType,
            String sourceId,
            int sourceAmendmentNo,
            String customerId,
            String currencyCode,
            BigDecimal totalAmount,
            OrderState state,
            UUID parentOrderId,
            ChangeOrderAction changeAction,
            String changeReason,
            long version,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    record OrderLineRecord(
            UUID id,
            UUID orderId,
            String tenantId,
            int lineNo,
            String productExternalId,
            String productName,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal netAmount,
            OrderLineState state,
            Instant pnrCrossedAt,
            String pnrStep
    ) {
    }
}
