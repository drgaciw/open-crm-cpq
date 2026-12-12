package com.opencrm.ai.ledger;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-511 / DRG-523 (V7): JDBC repository for {@code ai.agent_spend_reservations}.
 * Uses PostgreSQL {@code pg_advisory_xact_lock} for atomic cross-replica budget serialization.
 */
@Repository
public class AgentSpendReservationRepository {

    public enum SpendReservationStatus {
        RESERVED,
        SETTLED,
        UNCERTAIN_HELD,
        DENIED,
        DROPPED_SATURATION
    }

    public record AgentSpendReservationRow(
            UUID id,
            String tenantId,
            String taskId,
            String idempotencyKey,
            String routeKey,
            String providerKind,
            String tariffVersion,
            String currency,
            long sharedInputTokens,
            long questionTokens,
            long inputTokens,
            long outputTokens,
            BigDecimal reservedCostUsd,
            BigDecimal actualCostUsd,
            BigDecimal gatewayFeeUsd,
            SpendReservationStatus status,
            String dataScope,
            String denialReason,
            Instant createdAt,
            Instant updatedAt) {
    }

    private final JdbcTemplate jdbc;

    public AgentSpendReservationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static RowMapper<AgentSpendReservationRow> mapper() {
        return (rs, rowNum) -> new AgentSpendReservationRow(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("task_id"),
                rs.getString("idempotency_key"),
                rs.getString("route_key"),
                rs.getString("provider_kind"),
                rs.getString("tariff_version"),
                rs.getString("currency"),
                rs.getLong("shared_input_tokens"),
                rs.getLong("question_tokens"),
                rs.getLong("input_tokens"),
                rs.getLong("output_tokens"),
                rs.getBigDecimal("reserved_cost_usd"),
                rs.getBigDecimal("actual_cost_usd"),
                rs.getBigDecimal("gateway_fee_usd"),
                SpendReservationStatus.valueOf(rs.getString("status")),
                rs.getString("data_scope"),
                rs.getString("denial_reason"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    }

    /**
     * Acquires a PostgreSQL transaction-scoped advisory lock per tenant so concurrent replicas
     * serialize budget checks and reservations atomically.
     */
    public void acquireTenantBudgetLock(String tenantId) {
        jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtext('ai_spend_budget:' || ?))", Object.class, tenantId);
    }

    public void insert(AgentSpendReservationRow row) {
        jdbc.update("""
                INSERT INTO ai.agent_spend_reservations (
                    id, tenant_id, task_id, idempotency_key, route_key, provider_kind, tariff_version,
                    currency, shared_input_tokens, question_tokens, input_tokens, output_tokens,
                    reserved_cost_usd, actual_cost_usd, gateway_fee_usd, status, data_scope,
                    denial_reason, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                row.id(), row.tenantId(), row.taskId(), row.idempotencyKey(), row.routeKey(),
                row.providerKind(), row.tariffVersion(), row.currency(),
                row.sharedInputTokens(), row.questionTokens(), row.inputTokens(), row.outputTokens(),
                row.reservedCostUsd(), row.actualCostUsd(), row.gatewayFeeUsd(),
                row.status().name(), row.dataScope(), row.denialReason(),
                ts(row.createdAt()), ts(row.updatedAt()));
    }

    public Optional<AgentSpendReservationRow> findByIdempotencyKey(String tenantId, String idempotencyKey) {
        return jdbc.query("""
                SELECT * FROM ai.agent_spend_reservations
                WHERE tenant_id = ? AND idempotency_key = ?
                """, mapper(), tenantId, idempotencyKey).stream().findFirst();
    }

    public Optional<AgentSpendReservationRow> findById(String tenantId, UUID id) {
        return jdbc.query("""
                SELECT * FROM ai.agent_spend_reservations
                WHERE tenant_id = ? AND id = ?
                """, mapper(), tenantId, id).stream().findFirst();
    }

    /**
     * Sums all committed ({@code SETTLED}), in-flight ({@code RESERVED}), and timeout-held
     * ({@code UNCERTAIN_HELD}) spend in USD for a tenant so held reservations are never bypassed.
     */
    public BigDecimal sumCommittedAndHeldSpendUsd(String tenantId) {
        BigDecimal total = jdbc.queryForObject("""
                SELECT COALESCE(SUM(COALESCE(actual_cost_usd, reserved_cost_usd) + gateway_fee_usd), 0)
                FROM ai.agent_spend_reservations
                WHERE tenant_id = ?
                  AND status IN ('RESERVED', 'SETTLED', 'UNCERTAIN_HELD')
                """, BigDecimal.class, tenantId);
        return total == null ? BigDecimal.ZERO : total;
    }

    public void updateSettlement(
            String tenantId,
            UUID id,
            SpendReservationStatus status,
            long inputTokens,
            long outputTokens,
            BigDecimal actualCostUsd,
            BigDecimal gatewayFeeUsd,
            String denialReason,
            Instant updatedAt) {
        jdbc.update("""
                UPDATE ai.agent_spend_reservations
                   SET status = ?,
                       input_tokens = ?,
                       output_tokens = ?,
                       actual_cost_usd = ?,
                       gateway_fee_usd = ?,
                       denial_reason = ?,
                       updated_at = ?
                 WHERE tenant_id = ? AND id = ?
                """,
                status.name(), inputTokens, outputTokens, actualCostUsd, gatewayFeeUsd,
                denialReason, ts(updatedAt), tenantId, id);
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
