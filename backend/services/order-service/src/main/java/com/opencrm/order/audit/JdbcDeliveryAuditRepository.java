package com.opencrm.order.audit;

import com.opencrm.order.domain.OrderLineState;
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
 * Strictly append-only PostgreSQL JDBC repository for {@code orders.delivery_audit_entries}
 * and {@code orders.orders.fulfilled_at} evaluation (DRG-468).
 */
public class JdbcDeliveryAuditRepository implements DeliveryAuditRepository {

    private final JdbcTemplate jdbc;
    private final RowMapper<DeliveryAuditEntry> entryMapper = this::mapEntry;

    public JdbcDeliveryAuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(DeliveryAuditEntry entry) {
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.delivery_audit_entries (
                        id, tenant_id, order_id, order_line_id, milestone,
                        actor_id, evidence_hash, detail, recorded_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """);
            ps.setObject(1, entry.id());
            ps.setString(2, entry.tenantId());
            ps.setObject(3, entry.orderId());
            if (entry.orderLineId() == null) {
                ps.setNull(4, Types.OTHER);
            } else {
                ps.setObject(4, entry.orderLineId());
            }
            ps.setString(5, entry.milestone().name());
            ps.setString(6, entry.actorId());
            ps.setString(7, entry.evidenceHash());
            ps.setString(8, entry.detail());
            ps.setTimestamp(9, Timestamp.from(entry.recordedAt()));
            return ps;
        });
    }

    @Override
    public List<DeliveryAuditEntry> findByOrderId(String tenantId, UUID orderId) {
        return jdbc.query(
                """
                SELECT id, tenant_id, order_id, order_line_id, milestone,
                       actor_id, evidence_hash, detail, recorded_at
                FROM orders.delivery_audit_entries
                WHERE tenant_id = ? AND order_id = ?
                ORDER BY recorded_at ASC, id ASC
                """,
                entryMapper,
                tenantId,
                orderId
        );
    }

    @Override
    public Optional<OrderHeaderSnapshot> findOrderHeader(UUID orderId) {
        return jdbc.query(
                """
                SELECT id, tenant_id, state, version, fulfilled_at
                FROM orders.orders
                WHERE id = ?
                """,
                (rs, rowNum) -> {
                    Timestamp fulfilledTs = rs.getTimestamp("fulfilled_at");
                    return new OrderHeaderSnapshot(
                            rs.getObject("id", UUID.class),
                            rs.getString("tenant_id"),
                            OrderState.valueOf(rs.getString("state")),
                            rs.getLong("version"),
                            fulfilledTs == null ? null : fulfilledTs.toInstant()
                    );
                },
                orderId
        ).stream().findFirst();
    }

    @Override
    public List<OrderLineState> findLineStates(UUID orderId) {
        return jdbc.query(
                "SELECT state FROM orders.order_lines WHERE order_id = ? ORDER BY line_no ASC",
                (rs, rowNum) -> OrderLineState.valueOf(rs.getString("state")),
                orderId
        );
    }

    @Override
    public boolean markOrderFulfilled(UUID orderId, long expectedVersion, Instant fulfilledAt) {
        int updated = jdbc.update(
                """
                UPDATE orders.orders
                SET state = 'FULFILLED',
                    fulfilled_at = ?,
                    updated_at = ?,
                    version = version + 1
                WHERE id = ? AND version = ?
                """,
                Timestamp.from(fulfilledAt),
                Timestamp.from(fulfilledAt),
                orderId,
                expectedVersion
        );
        return updated == 1;
    }

    private DeliveryAuditEntry mapEntry(ResultSet rs, int rowNum) throws SQLException {
        return new DeliveryAuditEntry(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("order_id", UUID.class),
                rs.getObject("order_line_id", UUID.class),
                DeliveryMilestone.valueOf(rs.getString("milestone")),
                rs.getString("actor_id"),
                rs.getString("evidence_hash"),
                rs.getString("detail"),
                rs.getTimestamp("recorded_at").toInstant()
        );
    }
}
