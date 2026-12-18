package com.opencrm.order.saga.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.order.saga.model.Q2rSagaStep;
import com.opencrm.order.saga.model.SagaHoldReason;
import com.opencrm.order.saga.model.SagaInstance;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.model.SagaStepDirection;
import com.opencrm.order.saga.model.SagaStepLogEntry;
import com.opencrm.order.saga.model.SagaStepOutcome;
import com.opencrm.order.saga.model.SagaStepReply;
import com.opencrm.order.saga.model.StepClass;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * PostgreSQL JDBC implementation of {@link SagaRepository} operating strictly on the {@code orders} schema.
 */
public class JdbcSagaRepository implements SagaRepository {

    private static final String SELECT_COLUMNS = """
            id, saga_type, correlation_id, quote_id, tenant_id, state, current_step, current_attempt,
            compensation_step, compensation_attempt, completed_steps, compensated_steps, skipped_steps,
            version, deadline_at, remaining_deadline_ms, hold_reason, pre_hold_state, payload_json,
            last_error, created_at, updated_at, completed_at, retry_ready_at
            """;

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<SagaInstance> sagaRowMapper = this::mapSagaInstance;
    private final RowMapper<SagaStepLogEntry> stepLogRowMapper = this::mapStepLogEntry;
    private final RowMapper<SagaStepReply> heldReplyRowMapper = this::mapHeldReply;

    public JdbcSagaRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public SagaInstance insert(SagaInstance instance) {
        try {
            jdbc.update(connection -> prepareInsert(connection, instance, false));
            return instance;
        } catch (DuplicateKeyException e) {
            throw new DuplicateSagaException(instance.sagaType(), instance.correlationId(), e);
        }
    }

    @Override
    public boolean insertIfAbsent(SagaInstance instance) {
        int rows = jdbc.update(connection -> prepareInsert(connection, instance, true));
        return rows == 1;
    }

    private java.sql.PreparedStatement prepareInsert(
            java.sql.Connection connection,
            SagaInstance instance,
            boolean onConflictDoNothing
    ) throws SQLException {
        String sql = """
                INSERT INTO orders.saga_instance (
                    id, saga_type, correlation_id, quote_id, tenant_id, state, current_step, current_attempt,
                    compensation_step, compensation_attempt, completed_steps, compensated_steps, skipped_steps,
                    version, deadline_at, remaining_deadline_ms, hold_reason, pre_hold_state, payload_json,
                    last_error, created_at, updated_at, completed_at, retry_ready_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """ + (onConflictDoNothing ? " ON CONFLICT (saga_type, correlation_id) DO NOTHING" : "");
        var ps = connection.prepareStatement(sql);
        ps.setObject(1, instance.id());
        ps.setString(2, instance.sagaType());
        ps.setString(3, instance.correlationId());
        ps.setString(4, instance.quoteId());
        ps.setString(5, instance.tenantId());
        ps.setString(6, instance.state().name());
        ps.setString(7, instance.currentStep() != null ? instance.currentStep().name() : null);
        ps.setInt(8, instance.currentAttempt());
        ps.setString(9, instance.compensationStep() != null ? instance.compensationStep().name() : null);
        ps.setInt(10, instance.compensationAttempt());
        ps.setString(11, writeSteps(instance.completedSteps()));
        ps.setString(12, writeSteps(instance.compensatedSteps()));
        ps.setString(13, writeSteps(instance.skippedSteps()));
        ps.setLong(14, instance.version());
        setTimestamp(ps, 15, instance.deadlineAt());
        setNullableLong(ps, 16, instance.remainingDeadlineMs());
        ps.setString(17, instance.holdReason() != null ? instance.holdReason().name() : null);
        ps.setString(18, instance.preHoldState() != null ? instance.preHoldState().name() : null);
        ps.setString(19, instance.payloadJson());
        ps.setString(20, instance.lastError());
        setTimestamp(ps, 21, instance.createdAt());
        setTimestamp(ps, 22, instance.updatedAt());
        setTimestamp(ps, 23, instance.completedAt());
        setTimestamp(ps, 24, instance.retryReadyAt());
        return ps;
    }

    @Override
    public SagaInstance updateWithOptimisticLock(SagaInstance instance, long expectedVersion) {
        int updated = jdbc.update(connection -> {
            var ps = connection.prepareStatement("""
                    UPDATE orders.saga_instance
                    SET state = ?, current_step = ?, current_attempt = ?,
                        compensation_step = ?, compensation_attempt = ?,
                        completed_steps = ?, compensated_steps = ?, skipped_steps = ?,
                        version = version + 1,
                        deadline_at = ?, remaining_deadline_ms = ?,
                        hold_reason = ?, pre_hold_state = ?,
                        payload_json = ?, last_error = ?,
                        updated_at = ?, completed_at = ?, retry_ready_at = ?
                    WHERE id = ? AND version = ?
                    """);
            ps.setString(1, instance.state().name());
            ps.setString(2, instance.currentStep() != null ? instance.currentStep().name() : null);
            ps.setInt(3, instance.currentAttempt());
            ps.setString(4, instance.compensationStep() != null ? instance.compensationStep().name() : null);
            ps.setInt(5, instance.compensationAttempt());
            ps.setString(6, writeSteps(instance.completedSteps()));
            ps.setString(7, writeSteps(instance.compensatedSteps()));
            ps.setString(8, writeSteps(instance.skippedSteps()));
            setTimestamp(ps, 9, instance.deadlineAt());
            setNullableLong(ps, 10, instance.remainingDeadlineMs());
            ps.setString(11, instance.holdReason() != null ? instance.holdReason().name() : null);
            ps.setString(12, instance.preHoldState() != null ? instance.preHoldState().name() : null);
            ps.setString(13, instance.payloadJson());
            ps.setString(14, instance.lastError());
            setTimestamp(ps, 15, instance.updatedAt());
            setTimestamp(ps, 16, instance.completedAt());
            setTimestamp(ps, 17, instance.retryReadyAt());
            ps.setObject(18, instance.id());
            ps.setLong(19, expectedVersion);
            return ps;
        });
        if (updated == 0) {
            throw new SagaOptimisticLockException(instance.id(), expectedVersion);
        }
        return new SagaInstance(
                instance.id(),
                instance.sagaType(),
                instance.correlationId(),
                instance.quoteId(),
                instance.tenantId(),
                instance.state(),
                instance.currentStep(),
                instance.currentAttempt(),
                instance.compensationStep(),
                instance.compensationAttempt(),
                instance.completedSteps(),
                instance.compensatedSteps(),
                instance.skippedSteps(),
                expectedVersion + 1,
                instance.deadlineAt(),
                instance.remainingDeadlineMs(),
                instance.holdReason(),
                instance.preHoldState(),
                instance.payloadJson(),
                instance.lastError(),
                instance.createdAt(),
                instance.updatedAt(),
                instance.completedAt(),
                instance.retryReadyAt()
        );
    }

    @Override
    public Optional<SagaInstance> findById(UUID id) {
        List<SagaInstance> rows = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE id = ?",
                sagaRowMapper,
                id
        );
        return rows.stream().findFirst();
    }

    @Override
    public SagaInstance withLockedSaga(UUID id, UnaryOperator<SagaInstance> mutation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Saga mutation must run inside a database transaction");
        }
        SagaInstance saga = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE id = ? FOR UPDATE",
                sagaRowMapper, id).stream().findFirst().orElseThrow(() -> new SagaNotFoundException(id));
        return mutation.apply(saga);
    }

    @Override
    public Optional<SagaInstance> findByIdAndTenantId(UUID id, String tenantId) {
        if (tenantId == null) {
            List<SagaInstance> rows = jdbc.query(
                    "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE id = ? AND tenant_id IS NULL",
                    sagaRowMapper,
                    id
            );
            return rows.stream().findFirst();
        }
        List<SagaInstance> rows = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE id = ? AND tenant_id = ?",
                sagaRowMapper,
                id,
                tenantId
        );
        return rows.stream().findFirst();
    }

    @Override
    public Optional<SagaInstance> findByTypeAndCorrelationId(String sagaType, String correlationId) {
        List<SagaInstance> rows = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE saga_type = ? AND correlation_id = ?",
                sagaRowMapper,
                sagaType,
                correlationId
        );
        return rows.stream().findFirst();
    }

    @Override
    public Optional<SagaInstance> findByQuoteIdAndTenantId(String quoteId, String tenantId) {
        if (tenantId == null) {
            List<SagaInstance> rows = jdbc.query(
                    "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE quote_id = ? AND tenant_id IS NULL",
                    sagaRowMapper,
                    quoteId
            );
            return rows.stream().findFirst();
        }
        List<SagaInstance> rows = jdbc.query(
                "SELECT " + SELECT_COLUMNS + " FROM orders.saga_instance WHERE quote_id = ? AND tenant_id = ?",
                sagaRowMapper,
                quoteId,
                tenantId
        );
        return rows.stream().findFirst();
    }

    @Override
    public List<SagaInstance> findByStateAndTenantId(SagaState state, String tenantId) {
        if (tenantId == null) {
            return jdbc.query(
                    "SELECT " + SELECT_COLUMNS
                            + " FROM orders.saga_instance WHERE state = ? AND tenant_id IS NULL ORDER BY created_at ASC, id ASC",
                    sagaRowMapper,
                    state.name()
            );
        }
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM orders.saga_instance WHERE state = ? AND tenant_id = ? ORDER BY created_at ASC, id ASC",
                sagaRowMapper,
                state.name(),
                tenantId
        );
    }

    @Override
    public List<SagaInstance> findByTenant(String tenantId, SagaState stateFilter) {
        if (tenantId == null || tenantId.isBlank()) {
            return List.of();
        }
        if (stateFilter == null) {
            return jdbc.query(
                    "SELECT " + SELECT_COLUMNS
                            + " FROM orders.saga_instance WHERE tenant_id = ? ORDER BY updated_at DESC, id ASC",
                    sagaRowMapper,
                    tenantId
            );
        }
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS
                        + " FROM orders.saga_instance WHERE tenant_id = ? AND state = ? ORDER BY updated_at DESC, id ASC",
                sagaRowMapper,
                tenantId,
                stateFilter.name()
        );
    }

    @Override
    public List<SagaInstance> leaseDueSagasForSweep(Instant now, int batchSize) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("FOR UPDATE SKIP LOCKED sweep must run inside a database transaction");
        }
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + """
                        FROM orders.saga_instance
                        WHERE state IN ('RUNNING', 'COMPENSATING')
                          AND deadline_at IS NOT NULL
                          AND deadline_at <= ?
                        ORDER BY deadline_at ASC, id ASC
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """,
                sagaRowMapper,
                Timestamp.from(now),
                batchSize
        );
    }

    @Override
    public List<SagaInstance> leaseDueRetriesForSweep(Instant now, int batchSize) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("FOR UPDATE SKIP LOCKED retry sweep must run inside a database transaction");
        }
        return jdbc.query(
                "SELECT " + SELECT_COLUMNS + """
                        FROM orders.saga_instance
                        WHERE state IN ('RUNNING', 'COMPENSATING')
                          AND retry_ready_at IS NOT NULL
                          AND retry_ready_at <= ?
                        ORDER BY retry_ready_at ASC, id ASC
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED
                        """,
                sagaRowMapper,
                Timestamp.from(now),
                batchSize
        );
    }

    @Override
    public boolean bufferHeldReply(SagaStepReply reply, Instant receivedAt) {
        // Manual resume can have a SERIALIZABLE snapshot from before this insert. Touch the already
        // locked parent only for a new reply so a stale locker gets SQLSTATE 40001 instead of draining
        // an invisible child. Keep the logical version and deadline unchanged.
        int rows = jdbc.update(connection -> {
            var ps = connection.prepareStatement("""
                    WITH buffered AS (
                        INSERT INTO orders.saga_held_replies (
                            id, saga_id, tenant_id, step_name, direction, attempt,
                            command_id, reply_status, retryable, error_message, causation_id, received_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT ON CONSTRAINT uq_saga_held_replies_key DO NOTHING
                        RETURNING saga_id
                    )
                    UPDATE orders.saga_instance SET version = version WHERE id IN (SELECT saga_id FROM buffered)
                    """);
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, reply.sagaId());
            ps.setString(3, reply.tenantId());
            ps.setString(4, reply.step().name());
            ps.setString(5, reply.direction().name());
            ps.setInt(6, reply.attempt());
            if (reply.commandId() != null) {
                ps.setObject(7, reply.commandId());
            } else {
                ps.setNull(7, Types.OTHER);
            }
            ps.setString(8, reply.status().name());
            ps.setBoolean(9, reply.retryable());
            ps.setString(10, reply.errorMessage());
            ps.setString(11, reply.causationId());
            setTimestamp(ps, 12, receivedAt);
            return ps;
        });
        return rows == 1;
    }

    @Override
    public List<SagaStepReply> drainHeldReplies(UUID sagaId) {
        List<SagaStepReply> replies = jdbc.query(
                """
                SELECT saga_id, tenant_id, step_name, direction, attempt,
                       command_id, reply_status, retryable, error_message, causation_id
                FROM orders.saga_held_replies
                WHERE saga_id = ?
                ORDER BY received_at ASC, id ASC
                FOR UPDATE
                """,
                heldReplyRowMapper,
                sagaId
        );
        if (!replies.isEmpty()) {
            jdbc.update("DELETE FROM orders.saga_held_replies WHERE saga_id = ?", sagaId);
        }
        return replies;
    }

    @Override
    public List<SagaStepReply> findHeldReplies(UUID sagaId) {
        return jdbc.query(
                """
                SELECT saga_id, tenant_id, step_name, direction, attempt,
                       command_id, reply_status, retryable, error_message, causation_id
                FROM orders.saga_held_replies
                WHERE saga_id = ?
                ORDER BY received_at ASC, id ASC
                """,
                heldReplyRowMapper,
                sagaId
        );
    }

    @Override
    public void appendStepLog(SagaStepLogEntry entry) {
        jdbc.update(connection -> {
            var ps = connection.prepareStatement("""
                    INSERT INTO orders.saga_step_log (
                        id, saga_id, tenant_id, step_name, step_class, direction, command_name, command_id,
                        attempt, outcome, correlation_id, causation_id, error_message, actor, reason, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """);
            ps.setObject(1, entry.id());
            ps.setObject(2, entry.sagaId());
            ps.setString(3, entry.tenantId());
            ps.setString(4, entry.step().name());
            ps.setString(5, entry.stepClass().name());
            ps.setString(6, entry.direction().name());
            ps.setString(7, entry.commandName());
            if (entry.commandId() != null) {
                ps.setObject(8, entry.commandId());
            } else {
                ps.setNull(8, Types.OTHER);
            }
            ps.setInt(9, entry.attempt());
            ps.setString(10, entry.outcome().name());
            ps.setString(11, entry.correlationId());
            ps.setString(12, entry.causationId());
            ps.setString(13, entry.errorMessage());
            ps.setString(14, entry.actor());
            ps.setString(15, entry.reason());
            setTimestamp(ps, 16, entry.createdAt());
            return ps;
        });
    }

    @Override
    public List<SagaStepLogEntry> findStepLogsBySagaId(UUID sagaId) {
        return jdbc.query(
                """
                SELECT id, saga_id, tenant_id, step_name, step_class, direction, command_name, command_id,
                       attempt, outcome, correlation_id, causation_id, error_message, actor, reason, created_at
                FROM orders.saga_step_log
                WHERE saga_id = ?
                ORDER BY created_at ASC, id ASC
                """,
                stepLogRowMapper,
                sagaId
        );
    }

    @Override
    public List<SagaStepLogEntry> findStepLogsBySagaIdAndTenantId(UUID sagaId, String tenantId) {
        if (tenantId == null) {
            return jdbc.query(
                    """
                    SELECT id, saga_id, tenant_id, step_name, step_class, direction, command_name, command_id,
                           attempt, outcome, correlation_id, causation_id, error_message, actor, reason, created_at
                    FROM orders.saga_step_log
                    WHERE saga_id = ? AND tenant_id IS NULL
                    ORDER BY created_at ASC, id ASC
                    """,
                    stepLogRowMapper,
                    sagaId
            );
        }
        return jdbc.query(
                """
                SELECT id, saga_id, tenant_id, step_name, step_class, direction, command_name, command_id,
                       attempt, outcome, correlation_id, causation_id, error_message, actor, reason, created_at
                FROM orders.saga_step_log
                WHERE saga_id = ? AND tenant_id = ?
                ORDER BY created_at ASC, id ASC
                """,
                stepLogRowMapper,
                sagaId,
                tenantId
        );
    }

    private SagaInstance mapSagaInstance(ResultSet rs, int rowNum) throws SQLException {
        String currentStepRaw = rs.getString("current_step");
        String compensationStepRaw = rs.getString("compensation_step");
        String holdReasonRaw = rs.getString("hold_reason");
        String preHoldStateRaw = rs.getString("pre_hold_state");
        long remainingRaw = rs.getLong("remaining_deadline_ms");
        Long remainingDeadlineMs = rs.wasNull() ? null : remainingRaw;

        return new SagaInstance(
                rs.getObject("id", UUID.class),
                rs.getString("saga_type"),
                rs.getString("correlation_id"),
                rs.getString("quote_id"),
                rs.getString("tenant_id"),
                SagaState.valueOf(rs.getString("state")),
                currentStepRaw != null ? Q2rSagaStep.valueOf(currentStepRaw) : null,
                rs.getInt("current_attempt"),
                compensationStepRaw != null ? Q2rSagaStep.valueOf(compensationStepRaw) : null,
                rs.getInt("compensation_attempt"),
                readSteps(rs.getString("completed_steps")),
                readSteps(rs.getString("compensated_steps")),
                readSteps(rs.getString("skipped_steps")),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("deadline_at")),
                remainingDeadlineMs,
                holdReasonRaw != null ? SagaHoldReason.valueOf(holdReasonRaw) : null,
                preHoldStateRaw != null ? SagaState.valueOf(preHoldStateRaw) : null,
                rs.getString("payload_json"),
                rs.getString("last_error"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                toInstant(rs.getTimestamp("completed_at")),
                toInstant(rs.getTimestamp("retry_ready_at"))
        );
    }

    private SagaStepReply mapHeldReply(ResultSet rs, int rowNum) throws SQLException {
        return new SagaStepReply(
                rs.getObject("saga_id", UUID.class),
                rs.getString("tenant_id"),
                Q2rSagaStep.valueOf(rs.getString("step_name")),
                SagaStepDirection.valueOf(rs.getString("direction")),
                rs.getInt("attempt"),
                rs.getObject("command_id", UUID.class),
                SagaStepReply.ReplyStatus.valueOf(rs.getString("reply_status")),
                rs.getBoolean("retryable"),
                rs.getString("error_message"),
                rs.getString("causation_id")
        );
    }

    private SagaStepLogEntry mapStepLogEntry(ResultSet rs, int rowNum) throws SQLException {
        return new SagaStepLogEntry(
                rs.getObject("id", UUID.class),
                rs.getObject("saga_id", UUID.class),
                rs.getString("tenant_id"),
                Q2rSagaStep.valueOf(rs.getString("step_name")),
                StepClass.valueOf(rs.getString("step_class")),
                SagaStepDirection.valueOf(rs.getString("direction")),
                rs.getString("command_name"),
                rs.getObject("command_id", UUID.class),
                rs.getInt("attempt"),
                SagaStepOutcome.valueOf(rs.getString("outcome")),
                rs.getString("correlation_id"),
                rs.getString("causation_id"),
                rs.getString("error_message"),
                rs.getString("actor"),
                rs.getString("reason"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private String writeSteps(List<Q2rSagaStep> steps) {
        try {
            return objectMapper.writeValueAsString(steps.stream().map(q2rSagaStep -> q2rSagaStep.name()).toList());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize saga step list", e);
        }
    }

    private List<Q2rSagaStep> readSteps(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> names = objectMapper.readValue(json, STRING_LIST_TYPE);
            return names.stream().map(Q2rSagaStep::valueOf).toList();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize saga step list: " + json, e);
        }
    }

    private static void setTimestamp(java.sql.PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }

    private static void setNullableLong(java.sql.PreparedStatement ps, int index, Long value) throws SQLException {
        if (value != null) {
            ps.setLong(index, value);
        } else {
            ps.setNull(index, Types.BIGINT);
        }
    }

    private static Instant toInstant(Timestamp ts) {
        return ts != null ? ts.toInstant() : null;
    }
}
