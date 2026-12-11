package com.opencrm.order.fulfillment;

import com.opencrm.order.domain.OrderLineState;
import com.opencrm.order.saga.model.StepClass;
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
 * PostgreSQL JDBC repository for {@code orders.fulfillment_requests}, {@code orders.fulfillment_step_log},
 * and per-line PNR/state updates on {@code orders.order_lines} (DRG-466).
 */
public class JdbcFulfillmentRepository implements FulfillmentRepository {

    private static final String REQUEST_COLUMNS = """
            id, tenant_id, order_id, order_line_id, line_state, current_step,
            pnr_crossed_at, failure_reason, version, created_at, updated_at
            """;

    private static final String STEP_LOG_COLUMNS = """
            id, tenant_id, fulfillment_request_id, step_name, step_class,
            direction, outcome, attempt, detail, recorded_at
            """;

    private final JdbcTemplate jdbc;
    private final RowMapper<FulfillmentRequest> requestMapper = this::mapRequest;
    private final RowMapper<FulfillmentStepLogEntry> logMapper = this::mapLogEntry;

    public JdbcFulfillmentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<OrderLineSummary> findOrderLine(UUID orderId, UUID orderLineId) {
        return jdbc.query(
                """
                SELECT id, order_id, tenant_id, state, pnr_crossed_at, pnr_step
                FROM orders.order_lines
                WHERE order_id = ? AND id = ?
                """,
                (rs, rowNum) -> {
                    Timestamp pnrTs = rs.getTimestamp("pnr_crossed_at");
                    return new OrderLineSummary(
                            rs.getObject("id", UUID.class),
                            rs.getObject("order_id", UUID.class),
                            rs.getString("tenant_id"),
                            OrderLineState.valueOf(rs.getString("state")),
                            pnrTs == null ? null : pnrTs.toInstant(),
                            rs.getString("pnr_step")
                    );
                },
                orderId,
                orderLineId
        ).stream().findFirst();
    }

    @Override
    public boolean insertIfAbsent(FulfillmentRequest request) {
        int rows = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.fulfillment_requests (
                        id, tenant_id, order_id, order_line_id, line_state, current_step,
                        pnr_crossed_at, failure_reason, version, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT ON CONSTRAINT uq_fulfillment_requests_tenant_line DO NOTHING
                    """);
            ps.setObject(1, request.id());
            ps.setString(2, request.tenantId());
            ps.setObject(3, request.orderId());
            ps.setObject(4, request.orderLineId());
            ps.setString(5, request.lineState().name());
            ps.setString(6, request.currentStep() != null ? request.currentStep().name() : null);
            setTimestamp(ps, 7, request.pnrCrossedAt());
            ps.setString(8, request.failureReason());
            ps.setLong(9, request.version());
            setTimestamp(ps, 10, request.createdAt());
            setTimestamp(ps, 11, request.updatedAt());
            return ps;
        });
        return rows == 1;
    }

    @Override
    public Optional<FulfillmentRequest> findById(UUID id) {
        return jdbc.query(
                "SELECT " + REQUEST_COLUMNS + " FROM orders.fulfillment_requests WHERE id = ?",
                requestMapper,
                id
        ).stream().findFirst();
    }

    @Override
    public Optional<FulfillmentRequest> findByTenantAndLine(String tenantId, UUID orderLineId) {
        return jdbc.query(
                "SELECT " + REQUEST_COLUMNS
                        + " FROM orders.fulfillment_requests WHERE tenant_id = ? AND order_line_id = ?",
                requestMapper,
                tenantId,
                orderLineId
        ).stream().findFirst();
    }

    @Override
    public FulfillmentRequest updateWithOptimisticLock(FulfillmentRequest request, long expectedVersion) {
        int updated = jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    UPDATE orders.fulfillment_requests
                    SET line_state = ?,
                        current_step = ?,
                        pnr_crossed_at = ?,
                        failure_reason = ?,
                        version = version + 1,
                        updated_at = ?
                    WHERE id = ? AND tenant_id = ? AND version = ?
                    """);
            ps.setString(1, request.lineState().name());
            ps.setString(2, request.currentStep() != null ? request.currentStep().name() : null);
            setTimestamp(ps, 3, request.pnrCrossedAt());
            ps.setString(4, request.failureReason());
            setTimestamp(ps, 5, request.updatedAt());
            ps.setObject(6, request.id());
            ps.setString(7, request.tenantId());
            ps.setLong(8, expectedVersion);
            return ps;
        });
        if (updated == 0) {
            throw new FulfillmentOptimisticLockException(request.id(), expectedVersion);
        }
        return new FulfillmentRequest(
                request.id(),
                request.tenantId(),
                request.orderId(),
                request.orderLineId(),
                request.lineState(),
                request.currentStep(),
                request.pnrCrossedAt(),
                request.failureReason(),
                expectedVersion + 1,
                request.createdAt(),
                request.updatedAt()
        );
    }

    @Override
    public void appendStepLog(FulfillmentStepLogEntry entry) {
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO orders.fulfillment_step_log (
                        id, tenant_id, fulfillment_request_id, step_name, step_class,
                        direction, outcome, attempt, detail, recorded_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """);
            ps.setObject(1, entry.id());
            ps.setString(2, entry.tenantId());
            ps.setObject(3, entry.fulfillmentRequestId());
            ps.setString(4, entry.step().name());
            ps.setString(5, entry.stepClass().name());
            ps.setString(6, entry.direction().name());
            ps.setString(7, entry.outcome().name());
            ps.setInt(8, entry.attempt());
            ps.setString(9, entry.detail());
            setTimestamp(ps, 10, entry.recordedAt());
            return ps;
        });
    }

    @Override
    public List<FulfillmentStepLogEntry> findStepLog(UUID fulfillmentRequestId) {
        return jdbc.query(
                "SELECT " + STEP_LOG_COLUMNS
                        + " FROM orders.fulfillment_step_log WHERE fulfillment_request_id = ?"
                        + " ORDER BY recorded_at ASC, id ASC",
                logMapper,
                fulfillmentRequestId
        );
    }

    @Override
    public void updateOrderLineState(UUID orderLineId, OrderLineState newState, Instant updatedAt) {
        jdbc.update(
                "UPDATE orders.order_lines SET state = ?, version = version + 1, updated_at = ? WHERE id = ?",
                newState.name(),
                Timestamp.from(updatedAt),
                orderLineId
        );
    }

    @Override
    public void stampOrderLinePnr(UUID orderLineId, Instant pnrCrossedAt, FulfillmentStep pnrStep, Instant updatedAt) {
        jdbc.update(
                """
                UPDATE orders.order_lines
                SET pnr_crossed_at = COALESCE(pnr_crossed_at, ?),
                    pnr_step = COALESCE(pnr_step, ?),
                    version = version + 1,
                    updated_at = ?
                WHERE id = ?
                """,
                Timestamp.from(pnrCrossedAt),
                pnrStep.name(),
                Timestamp.from(updatedAt),
                orderLineId
        );
    }

    private FulfillmentRequest mapRequest(ResultSet rs, int rowNum) throws SQLException {
        String stepRaw = rs.getString("current_step");
        Timestamp pnrTs = rs.getTimestamp("pnr_crossed_at");
        return new FulfillmentRequest(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("order_id", UUID.class),
                rs.getObject("order_line_id", UUID.class),
                FulfillmentSagaState.valueOf(rs.getString("line_state")),
                stepRaw == null ? null : FulfillmentStep.valueOf(stepRaw),
                pnrTs == null ? null : pnrTs.toInstant(),
                rs.getString("failure_reason"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private FulfillmentStepLogEntry mapLogEntry(ResultSet rs, int rowNum) throws SQLException {
        return new FulfillmentStepLogEntry(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("fulfillment_request_id", UUID.class),
                FulfillmentStep.valueOf(rs.getString("step_name")),
                StepClass.valueOf(rs.getString("step_class")),
                FulfillmentStepLogEntry.Direction.valueOf(rs.getString("direction")),
                FulfillmentStepLogEntry.Outcome.valueOf(rs.getString("outcome")),
                rs.getInt("attempt"),
                rs.getString("detail"),
                rs.getTimestamp("recorded_at").toInstant()
        );
    }

    private static void setTimestamp(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setTimestamp(index, Timestamp.from(value));
        }
    }
}
