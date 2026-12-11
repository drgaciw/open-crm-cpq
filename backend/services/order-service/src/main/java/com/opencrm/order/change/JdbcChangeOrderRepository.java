package com.opencrm.order.change;

import com.opencrm.order.domain.OrderLine;
import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.domain.OrderSourceType;
import com.opencrm.order.domain.OrderState;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** PostgreSQL JDBC repository for DRG-467 change orders and in-flight line revisions in schema {@code orders}. */
public class JdbcChangeOrderRepository implements ChangeOrderRepository {

    private static final String HEADER_COLUMNS = """
            id, tenant_id, source_type, source_id, source_amendment_no, customer_id, currency_code,
            total_amount, state, parent_order_id, change_action, change_reason, version, created_at, updated_at
            """;

    private final JdbcTemplate jdbc;
    private final RowMapper<OrderHeaderRecord> headerMapper = this::mapHeader;
    private final RowMapper<OrderLineRecord> lineMapper = this::mapLine;

    public JdbcChangeOrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<OrderHeaderRecord> findOrderById(UUID orderId) {
        return jdbc.query(
                "SELECT " + HEADER_COLUMNS + " FROM orders.orders WHERE id = ?",
                headerMapper,
                orderId
        ).stream().findFirst();
    }

    @Override
    public Optional<OrderHeaderRecord> findOrderBySource(
            String tenantId,
            OrderSourceType sourceType,
            String sourceId,
            int sourceAmendmentNo) {
        return jdbc.query(
                "SELECT " + HEADER_COLUMNS
                        + " FROM orders.orders WHERE tenant_id = ? AND source_type = ? AND source_id = ? AND source_amendment_no = ?",
                headerMapper,
                tenantId,
                sourceType.name(),
                sourceId,
                sourceAmendmentNo
        ).stream().findFirst();
    }

    @Override
    public Optional<OrderLineRecord> findOrderLine(UUID orderId, UUID orderLineId) {
        return jdbc.query(
                """
                SELECT id, order_id, tenant_id, line_no, product_external_id, product_name,
                       quantity, unit_price, net_amount, state, pnr_crossed_at, pnr_step
                FROM orders.order_lines
                WHERE order_id = ? AND id = ?
                """,
                lineMapper,
                orderId,
                orderLineId
        ).stream().findFirst();
    }

    @Override
    public boolean insertChangeOrderIfAbsent(OrderHeaderRecord changeOrder) {
        int rows = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.orders (
                        id, tenant_id, source_type, source_id, source_amendment_no, customer_id,
                        currency_code, total_amount, state, parent_order_id, change_action,
                        change_reason, version, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT ON CONSTRAINT uq_orders_source DO NOTHING
                    """);
            ps.setObject(1, changeOrder.id());
            ps.setString(2, changeOrder.tenantId());
            ps.setString(3, changeOrder.sourceType().name());
            ps.setString(4, changeOrder.sourceId());
            ps.setInt(5, changeOrder.sourceAmendmentNo());
            ps.setString(6, changeOrder.customerId());
            ps.setString(7, changeOrder.currencyCode());
            ps.setBigDecimal(8, changeOrder.totalAmount());
            ps.setString(9, changeOrder.state().name());
            if (changeOrder.parentOrderId() == null) {
                ps.setNull(10, Types.OTHER);
            } else {
                ps.setObject(10, changeOrder.parentOrderId());
            }
            ps.setString(11, changeOrder.changeAction() == null ? null : changeOrder.changeAction().name());
            ps.setString(12, changeOrder.changeReason());
            ps.setLong(13, changeOrder.version());
            ps.setTimestamp(14, Timestamp.from(changeOrder.createdAt()));
            ps.setTimestamp(15, Timestamp.from(changeOrder.updatedAt()));
            return ps;
        });
        return rows == 1;
    }

    @Override
    public void insertChangeOrderLines(List<OrderLine> lines) {
        for (OrderLine line : lines) {
            jdbc.update(connection -> {
                PreparedStatement ps = connection.prepareStatement("""
                        INSERT INTO orders.order_lines (
                            id, order_id, tenant_id, line_no, source_line_uuid, product_external_id,
                            product_name, quantity, unit_price, net_amount, state, version, created_at, updated_at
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
                ps.setTimestamp(13, Timestamp.from(line.createdAt()));
                ps.setTimestamp(14, Timestamp.from(line.updatedAt()));
                return ps;
            });
        }
    }

    @Override
    public void updateInFlightLineRevision(
            UUID orderLineId,
            int newQuantity,
            BigDecimal newUnitPrice,
            BigDecimal newNetAmount,
            Instant updatedAt) {
        jdbc.update(
                """
                UPDATE orders.order_lines
                SET quantity = ?,
                    unit_price = ?,
                    net_amount = ?,
                    version = version + 1,
                    updated_at = ?
                WHERE id = ?
                """,
                newQuantity,
                newUnitPrice,
                newNetAmount,
                Timestamp.from(updatedAt),
                orderLineId
        );
    }

    @Override
    public void cancelInFlightLine(UUID orderLineId, Instant updatedAt) {
        jdbc.update(
                """
                UPDATE orders.order_lines
                SET state = 'CANCELLED',
                    version = version + 1,
                    updated_at = ?
                WHERE id = ?
                """,
                Timestamp.from(updatedAt),
                orderLineId
        );
    }

    private OrderHeaderRecord mapHeader(ResultSet rs, int rowNum) throws SQLException {
        String actionRaw = rs.getString("change_action");
        return new OrderHeaderRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                OrderSourceType.valueOf(rs.getString("source_type")),
                rs.getString("source_id"),
                rs.getInt("source_amendment_no"),
                rs.getString("customer_id"),
                rs.getString("currency_code"),
                rs.getBigDecimal("total_amount"),
                OrderState.valueOf(rs.getString("state")),
                rs.getObject("parent_order_id", UUID.class),
                actionRaw == null ? null : ChangeOrderAction.valueOf(actionRaw),
                rs.getString("change_reason"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private OrderLineRecord mapLine(ResultSet rs, int rowNum) throws SQLException {
        Timestamp pnrTs = rs.getTimestamp("pnr_crossed_at");
        return new OrderLineRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("order_id", UUID.class),
                rs.getString("tenant_id"),
                rs.getInt("line_no"),
                rs.getString("product_external_id"),
                rs.getString("product_name"),
                rs.getInt("quantity"),
                rs.getBigDecimal("unit_price"),
                rs.getBigDecimal("net_amount"),
                OrderLineState.valueOf(rs.getString("state")),
                pnrTs == null ? null : pnrTs.toInstant(),
                rs.getString("pnr_step")
        );
    }
}
