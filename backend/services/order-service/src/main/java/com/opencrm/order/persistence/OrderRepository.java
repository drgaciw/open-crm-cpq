package com.opencrm.order.persistence;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderCancellationFence;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderSourceType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence boundary for {@code orders.orders}, {@code orders.order_lines}, and
 * {@code orders.order_cancellation_fences} (DRG-464 / DRG-1018 / BC-08-01).
 */
public interface OrderRepository {

    /**
     * Acquires a transaction-scoped lock on {@code (sourceType, sourceId, sourceAmendmentNo)} so concurrent
     * {@code SubmitOrder} and {@code CancelOrder} commands for the same business key serialize atomically.
     */
    default void lockSourceKey(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
        // Default no-op for single-threaded in-memory fakes; JDBC implementation uses pg_advisory_xact_lock.
    }

    /** Inserts the order if its unique source key is absent; returns {@code true} if inserted, {@code false} on conflict. */
    boolean insertIfAbsent(Order order);

    /** Optimistic-locked update on {@code orders.orders}; increments {@code version}. */
    Order updateWithOptimisticLock(Order order, long expectedVersion);

    Optional<Order> findById(UUID id);

    Optional<Order> findBySource(String tenantId, OrderSourceType sourceType, String sourceId, int sourceAmendmentNo);

    /** Lookup across tenants to detect cross-tenant collisions on globally unique quote/contract source IDs. */
    Optional<Order> findBySourceAnyTenant(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo);

    /**
     * Persists a business-key cancellation fence if absent; returns {@code true} if inserted, {@code false} if
     * a fence already exists for {@code (sourceType, sourceId, sourceAmendmentNo)}.
     */
    boolean insertCancellationFenceIfAbsent(OrderCancellationFence fence);

    /** Looks up any persisted cancellation fence across tenants for {@code (sourceType, sourceId, sourceAmendmentNo)}. */
    Optional<OrderCancellationFence> findCancellationFence(
            OrderSourceType sourceType, String sourceId, int sourceAmendmentNo);

    void insertLines(List<OrderLine> lines);

    List<OrderLine> findLinesByOrderId(UUID orderId);

    int cancelPendingLines(UUID orderId, Instant now);
}
