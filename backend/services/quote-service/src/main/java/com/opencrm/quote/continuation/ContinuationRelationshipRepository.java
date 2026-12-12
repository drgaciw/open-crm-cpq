package com.opencrm.quote.continuation;

import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentLineMapping;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.ContinuationRelationshipDecision;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryEventType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryRecord;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.MappingStatus;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipDecisionType;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.RelationshipType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * JDBC repository for Flyway V1_33 continuation relationship &amp; amendment mapping dispute tables:
 * {@code quote.continuation_relationship_decisions}, {@code quote.amendment_mapping_disputes},
 * and append-only {@code quote.amendment_mapping_dispute_history}.
 */
@Repository
public class ContinuationRelationshipRepository {

    private final JdbcTemplate jdbc;

    public ContinuationRelationshipRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static RowMapper<ContinuationRelationshipDecision> decisionMapper() {
        return (rs, rowNum) -> new ContinuationRelationshipDecision(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("continuation_id"),
                rs.getInt("line_number"),
                rs.getString("source_sku"),
                rs.getString("target_sku"),
                rs.getString("lifecycle_intent"),
                rs.getString("relationship_type") == null ? null : RelationshipType.valueOf(rs.getString("relationship_type")),
                rs.getString("relationship_version"),
                RelationshipDecisionType.valueOf(rs.getString("decision")),
                rs.getString("reason_code"),
                instant(rs.getTimestamp("decided_at")));
    }

    private static RowMapper<AmendmentLineMapping> mappingMapper() {
        return (rs, rowNum) -> new AmendmentLineMapping(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("amendment_id"),
                rs.getInt("line_number"),
                rs.getString("source_sku"),
                rs.getString("proposed_target_sku"),
                rs.getString("resolved_target_sku"),
                rs.getString("mapping_version"),
                MappingStatus.valueOf(rs.getString("status")),
                rs.getString("disputed_by"),
                rs.getString("dispute_reason"),
                rs.getString("resolved_by"),
                rs.getString("resolution_reason"),
                rs.getBoolean("revalidated_after_resolution"),
                rs.getBoolean("repriced_after_resolution"),
                rs.getBoolean("approvals_refreshed_after_resolution"),
                instant(rs.getTimestamp("updated_at")));
    }

    private static RowMapper<DisputeHistoryRecord> historyMapper() {
        return (rs, rowNum) -> new DisputeHistoryRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("amendment_id"),
                rs.getInt("line_number"),
                DisputeHistoryEventType.valueOf(rs.getString("event_type")),
                rs.getString("actor_id"),
                rs.getString("actor_role"),
                rs.getString("mapping_version"),
                rs.getString("previous_target_sku"),
                rs.getString("target_sku"),
                rs.getString("reason"),
                instant(rs.getTimestamp("occurred_at")));
    }

    public void upsertDecision(ContinuationRelationshipDecision decision) {
        jdbc.update("""
                INSERT INTO quote.continuation_relationship_decisions (
                    id, tenant_id, continuation_id, line_number, source_sku, target_sku,
                    lifecycle_intent, relationship_type, relationship_version, decision,
                    reason_code, decided_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, continuation_id, line_number) DO UPDATE
                   SET source_sku = EXCLUDED.source_sku,
                       target_sku = EXCLUDED.target_sku,
                       lifecycle_intent = EXCLUDED.lifecycle_intent,
                       relationship_type = EXCLUDED.relationship_type,
                       relationship_version = EXCLUDED.relationship_version,
                       decision = EXCLUDED.decision,
                       reason_code = EXCLUDED.reason_code,
                       decided_at = EXCLUDED.decided_at
                """,
                decision.id(), decision.tenantId(), decision.continuationId(), decision.lineNumber(),
                decision.sourceSku(), decision.targetSku(), decision.lifecycleIntent(),
                decision.relationshipType() == null ? null : decision.relationshipType().name(),
                decision.relationshipVersion(), decision.decision().name(),
                decision.reasonCode(), ts(decision.decidedAt()));
    }

    public List<ContinuationRelationshipDecision> findDecisions(String tenantId, String continuationId) {
        return jdbc.query("""
                SELECT * FROM quote.continuation_relationship_decisions
                 WHERE tenant_id = ? AND continuation_id = ?
                 ORDER BY line_number ASC
                """, decisionMapper(), tenantId, continuationId);
    }

    public void upsertMapping(AmendmentLineMapping mapping) {
        jdbc.update("""
                INSERT INTO quote.amendment_mapping_disputes (
                    id, tenant_id, amendment_id, line_number, source_sku, proposed_target_sku,
                    resolved_target_sku, mapping_version, status, disputed_by, dispute_reason,
                    resolved_by, resolution_reason, revalidated_after_resolution,
                    repriced_after_resolution, approvals_refreshed_after_resolution, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, amendment_id, line_number) DO UPDATE
                   SET resolved_target_sku = EXCLUDED.resolved_target_sku,
                       mapping_version = EXCLUDED.mapping_version,
                       status = EXCLUDED.status,
                       disputed_by = EXCLUDED.disputed_by,
                       dispute_reason = EXCLUDED.dispute_reason,
                       resolved_by = EXCLUDED.resolved_by,
                       resolution_reason = EXCLUDED.resolution_reason,
                       revalidated_after_resolution = EXCLUDED.revalidated_after_resolution,
                       repriced_after_resolution = EXCLUDED.repriced_after_resolution,
                       approvals_refreshed_after_resolution = EXCLUDED.approvals_refreshed_after_resolution,
                       updated_at = EXCLUDED.updated_at
                """,
                mapping.id(), mapping.tenantId(), mapping.amendmentId(), mapping.lineNumber(),
                mapping.sourceSku(), mapping.proposedTargetSku(), mapping.resolvedTargetSku(),
                mapping.mappingVersion(), mapping.status().name(), mapping.disputedBy(),
                mapping.disputeReason(), mapping.resolvedBy(), mapping.resolutionReason(),
                mapping.revalidatedAfterResolution(), mapping.repricedAfterResolution(),
                mapping.approvalsRefreshedAfterResolution(), ts(mapping.updatedAt()));
    }

    public List<AmendmentLineMapping> findMappings(String tenantId, String amendmentId) {
        return jdbc.query("""
                SELECT * FROM quote.amendment_mapping_disputes
                 WHERE tenant_id = ? AND amendment_id = ?
                 ORDER BY line_number ASC
                """, mappingMapper(), tenantId, amendmentId);
    }

    public void appendHistory(DisputeHistoryRecord record) {
        jdbc.update("""
                INSERT INTO quote.amendment_mapping_dispute_history (
                    id, tenant_id, amendment_id, line_number, event_type, actor_id, actor_role,
                    mapping_version, previous_target_sku, target_sku, reason, occurred_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                record.id(), record.tenantId(), record.amendmentId(), record.lineNumber(),
                record.eventType().name(), record.actorId(), record.actorRole(),
                record.mappingVersion(), record.previousTargetSku(), record.targetSku(),
                record.reason(), ts(record.occurredAt()));
    }

    public List<DisputeHistoryRecord> findHistory(String tenantId, String amendmentId) {
        return jdbc.query("""
                SELECT * FROM quote.amendment_mapping_dispute_history
                 WHERE tenant_id = ? AND amendment_id = ?
                 ORDER BY occurred_at ASC, id ASC
                """, historyMapper(), tenantId, amendmentId);
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
