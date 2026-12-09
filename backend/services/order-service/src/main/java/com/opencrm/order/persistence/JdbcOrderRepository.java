package com.opencrm.order.persistence;

import com.opencrm.order.domain.Order;
import com.opencrm.order.domain.OrderCancellationFence;
import com.opencrm.order.domain.OrderHoldReason;
import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * PostgreSQL JDBC implementation of {@link OrderRepository} operating strictly on the {@code orders} schema.
 */
public class JdbcOrderRepository implements OrderRepository {

    private static final String ORDER_COLUMNS = """
            id, tenant_id, source_type, source_id, source_amendment_no, customer_id, currency_code,
            total_amount, state, hold_reason, pre_hold_state, version, created_at, updated_at,
            cancelled_at, cancel_reason
            """;

    private static final String LINE_COLUMNS = """
            id, order_id, tenant_id, line_no, source_line_uuid, product_external_id, product_name,
            quantity, unit_price, net_amount, state, version, created_at, updated_at
            """;

    private final JdbcTemplate jdbc;
    private final RowMapper<Order> orderRowMapper = this::mapOrder;
    private final RowMapper<OrderLine> lineRowMapper = this::mapLine;
    private final RowMapper<OrderCancellationFence> fenceRowMapper = this::mapFence;

    public JdbcOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void lockSourceKey(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
        String key = sourceType.name() + ":" + sourceId + ":" + sourceAmendmentNo;
        jdbc.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                rs -> null,
                key
        );
    }

    @Override
    public boolean insertIfAbsent(Order order) {
        int rows = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.orders (
                        id, tenant_id, source_type, source_id, source_amendment_no, customer_id, currency_code,
                        total_amount, state, hold_reason, pre_hold_state, version, created_at, updated_at,
                        cancelled_at, cancel_reason
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT ON CONSTRAINT uq_orders_source DO NOTHING
                    """);
            ps.setObject(1, order.id());
            ps.setString(2, order.tenantId());
            ps.setString(3, order.sourceType().name());
            ps.setString(4, order.sourceId());
            ps.setInt(5, order.sourceAmendmentNo());
            ps.setString(6, order.customerId());
            ps.setString(7, order.currencyCode());
            ps.setBigDecimal(8, order.totalAmount());
            ps.setString(9, order.state().name());
            ps.setString(10, order.holdReason() != null ? order.holdReason().name() : null);
            ps.setString(11, order.preHoldState() != null ? order.preHoldState().name() : null);
            ps.setLong(12, order.version());
            setTimestamp(ps, 13, order.createdAt());
            setTimestamp(ps, 14, order.updatedAt());
            setTimestamp(ps, 15, order.cancelledAt());
            ps.setString(16, order.cancelReason());
            return ps;
        });
        return rows == 1;
    }

    @Override
    public Order updateWithOptimisticLock(Order order, long expectedVersion) {
        int updated = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    UPDATE orders.orders
                    SET customer_id = ?, currency_code = ?, total_amount = ?,
                        state = ?, hold_reason = ?, pre_hold_state = ?,
                        version = version + 1, updated_at = ?, cancelled_at = ?, cancel_reason = ?
                    WHERE id = ? AND version = ?
                    """);
            ps.setString(1, order.customerId());
            ps.setString(2, order.currencyCode());
            ps.setBigDecimal(3, order.totalAmount());
            ps.setString(4, order.state().name());
            ps.setString(5, order.holdReason() != null ? order.holdReason().name() : null);
            ps.setString(6, order.preHoldState() != null ? order.preHoldState().name() : null);
            setTimestamp(ps, 7, order.updatedAt());
            setTimestamp(ps, 8, order.cancelledAt());
            ps.setString(9, order.cancelReason());
            ps.setObject(10, order.id());
            ps.setLong(11, expectedVersion);
            return ps;
        });
        if (updated == 0) {
            throw new OrderOptimisticLockException(order.id(), expectedVersion);
        }
        return new Order(
                order.id(),
                order.tenantId(),
                order.sourceType(),
                order.sourceId(),
                order.sourceAmendmentNo(),
                order.customerId(),
                order.currencyCode(),
                order.totalAmount(),
                order.state(),
                order.holdReason(),
                order.preHoldState(),
                expectedVersion + 1,
                order.createdAt(),
                order.updatedAt(),
                order.cancelledAt(),
                order.cancelReason()
        );
    }

    @Override
    public Optional<Order> findById(UUID id) {
        return jdbc.query(
                "SELECT " + ORDER_COLUMNS + " FROM orders.orders WHERE id = ?",
                orderRowMapper,
                id
        ).stream().findFirst();
    }

    @Override
    public Optional<Order> findBySource(
            String tenantId, OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
        if (tenantId == null) {
            return jdbc.query(
                    "SELECT " + ORDER_COLUMNS
                            + " FROM orders.orders WHERE tenant_id IS NULL AND source_type = ? AND source_id = ? AND source_amendment_no = ?",
                    orderRowMapper,
                    sourceType.name(),
                    sourceId,
                    sourceAmendmentNo
            ).stream().findFirst();
        }
        return jdbc.query(
                "SELECT " + ORDER_COLUMNS
                        + " FROM orders.orders WHERE tenant_id = ? AND source_type = ? AND source_id = ? AND source_amendment_no = ?",
                orderRowMapper,
                tenantId,
                sourceType.name(),
                sourceId,
                sourceAmendmentNo
        ).stream().findFirst();
    }

    @Override
    public Optional<Order> findBySourceAnyTenant(OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
        return jdbc.query(
                "SELECT " + ORDER_COLUMNS
                        + " FROM orders.orders WHERE source_type = ? AND source_id = ? AND source_amendment_no = ? ORDER BY created_at ASC, id ASC",
                orderRowMapper,
                sourceType.name(),
                sourceId,
                sourceAmendmentNo
        ).stream().findFirst();
    }

    @Override
    public boolean insertCancellationFenceIfAbsent(OrderCancellationFence fence) {
        int rows = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.order_cancellation_fences (
                        source_type, source_id, source_amendment_no, tenant_id,
                        command_id, saga_id, reason, cancelled_at, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (source_type, source_id, source_amendment_no) DO NOTHING
                    """);
            ps.setString(1, fence.sourceType().name());
            ps.setString(2, fence.sourceId());
            ps.setInt(3, fence.sourceAmendmentNo());
            ps.setString(4, fence.tenantId());
            ps.setString(5, fence.commandId());
            ps.setString(6, fence.sagaId());
            ps.setString(7, fence.reason());
            setTimestamp(ps, 8, fence.cancelledAt());
            setTimestamp(ps, 9, fence.cancelledAt());
            return ps;
        });
        return rows == 1;
    }

    @Override
    public Optional<OrderCancellationFence> findCancellationFence(
            OrderSourceType sourceType, String sourceId, int sourceAmendmentNo) {
        return jdbc.query(
                """
                SELECT source_type, source_id, source_amendment_no, tenant_id,
                       command_id, saga_id, reason, cancelled_at
                FROM orders.order_cancellation_fences
                WHERE source_type = ? AND source_id = ? AND source_amendment_no = ?
                """,
                fenceRowMapper,
                sourceType.name(),
                sourceId,
                sourceAmendmentNo
        ).stream().findFirst();
    }

    @Override
    public void insertLines(List<OrderLine> lines) {
        for (OrderLine line : lines) {
            jdbc.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO orders.order_lines (
                            id, order_id, tenant_id, line_no, source_line_uuid, product_external_id, product_name,
                            quantity, unit_price, net_amount, state, version, created_at, updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """);
                ps.setObject(1, line.id());
                ps.setObject(2, line.orderId());
                ps.setString(3, line.tenantId());
                ps.setInt(4, line.lineNo());
                ps.setString(5, line.sourceLineUuid());
                ps.setString(6, line.productExternalId());
                ps.setString(7, line.productName());
                ps.setInt(8, line.quantity());
                ps.setBigDecimal(9, line.unitPrice());
                ps.setBigDecimal(10, line.netAmount());
                ps.setString(11, line.state().name());
                ps.setLong(12, line.version());
                setTimestamp(ps, 13, line.createdAt());
                setTimestamp(ps, 14, line.updatedAt());
                return ps;
            });
        }
    }

    @Override
    public List<OrderLine> findLinesByOrderId(UUID orderId) {
        return jdbc.query(
                "SELECT " + LINE_COLUMNS + " FROM orders.order_lines WHERE order_id = ? ORDER BY line_no ASC",
                lineRowMapper,
                orderId
        );
    }

    @Override
    public int cancelPendingLines(UUID orderId, Instant now) {
        return jdbc.update(
                """
                UPDATE orders.order_lines
                SET state = 'CANCELLED', version = version + 1, updated_at = ?
                WHERE order_id = ? AND state = 'PENDING'
                """,
                Timestamp.from(now),
                orderId
        );
    }

    private Order mapOrder(ResultSet rs, int rowNum) throws SQLException {
        String holdReasonRaw = rs.getString("hold_reason");
        String preHoldRaw = rs.getString("pre_hold_state");
        return new Order(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                OrderSourceType.valueOf(rs.getString("source_type")),
                rs.getString("source_id"),
                rs.getInt("source_amendment_no"),
                rs.getString("customer_id"),
                rs.getString("currency_code"),
                rs.getBigDecimal("total_amount"),
                OrderState.valueOf(rs.getString("state")),
                holdReasonRaw != null ? OrderHoldReason.valueOf(holdReasonRaw) : null,
                preHoldRaw != null ? OrderState.valueOf(preHoldRaw) : null,
                rs.getLong("version"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                toInstant(rs.getTimestamp("cancelled_at")),
                rs.getString("cancel_reason")
        );
    }

    private OrderLine mapLine(ResultSet rs, int rowNum) throws SQLException {
        return new OrderLine(
                rs.getObject("id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getString("tenant_id"),
                rs.getInt("line_no"),
                rs.getString("source_line_uuid"),
                rs.getString("product_external_id"),
                rs.getString("product_name"),
                rs.getInt("quantity"),
                rs.getBigDecimal("unit_price"),
                rs.getBigDecimal("net_amount"),
                OrderLineState.valueOf(rs.getString("state")),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private OrderCancellationFence mapFence(ResultSet rs, int rowNum) throws SQLException {
        return new OrderCancellationFence(
                OrderSourceType.valueOf(rs.getString("source_type")),
                rs.getString("source_id"),
                rs.getInt("source_amendment_no"),
                rs.getString("tenant_id"),
                rs.getString("command_id"),
                rs.getString("saga_id"),
                rs.getString("reason"),
                toInstant(rs.getTimestamp("cancelled_at"))
        );
    }

    private static void setTimestamp(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
