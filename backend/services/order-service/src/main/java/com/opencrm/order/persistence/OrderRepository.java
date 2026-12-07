package com.opencrm.order.persistence;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderSourceType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for {@code orders.orders} and {@code orders.order_lines} (DRG-464 / BC-08-01).
 */
public interface OrderRepository {

    /** Inserts the order if its unique source key is absent; returns {@code true} if inserted, {@code false} on conflict. */
    boolean insertIfAbsent(Order order);

    /** Optimistic-locked update on {@code orders.orders}; increments {@code version}. */
    Order updateWithOptimisticLock(Order order, long expectedVersion);

    Optional<Order> findById(UUID id);

    Optional<Order> findBySource(String tenantId, OrderSourceType sourceType, String sourceId, int sourceAmendmentNo);

    /** Lookup across tenants to detect cross-tenant collisions on globally unique quote/contract source IDs. */
    Optional<Order> findBySourceAnyTenant(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo);

    void insertLines(List<OrderLine> lines);

    List<OrderLine> findLinesByOrderId(UUID orderId);

    int cancelPendingLines(UUID orderId, Instant now);
}
