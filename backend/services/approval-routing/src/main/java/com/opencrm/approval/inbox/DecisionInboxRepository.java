package com.opencrm.approval.inbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionCardStatus;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxAction;
import com.opencrm.approval.inbox.DecisionInboxModels.EvidenceCitation;
import com.opencrm.approval.inbox.DecisionInboxModels.RevisionDiffEntry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC repository for V1_21 {@code decision_inbox_cards}, {@code decision_inbox_dispositions},
 * and {@code decision_dismissal_quality_telemetry}.
 */
@Repository
public class DecisionInboxRepository {

    public record StoredCardRow(
            UUID id,
            String tenantId,
            String subjectType,
            String subjectId,
            int subjectRevision,
            String decisionQuestion,
            String businessRuleVerdict,
            String businessRuleTier,
            List<String> businessRuleReasonCodes,
            String modelRecommendedActionId,
            BigDecimal modelConfidence,
            String modelId,
            String advisoryEvaluationId,
            List<EvidenceCitation> evidenceCitations,
            List<String> missingInformation,
            List<String> alternatives,
            List<RevisionDiffEntry> revisionDiff,
            DecisionCardStatus status,
            Instant expiresAt,
            Instant createdAt,
            Instant updatedAt) {
        public StoredCardRow withStatus(DecisionCardStatus nextStatus, Instant now) {
            return new StoredCardRow(id, tenantId, subjectType, subjectId, subjectRevision, decisionQuestion,
                    businessRuleVerdict, businessRuleTier, businessRuleReasonCodes, modelRecommendedActionId,
                    modelConfidence, modelId, advisoryEvaluationId, evidenceCitations, missingInformation,
                    alternatives, revisionDiff, nextStatus, expiresAt, createdAt, now);
        }
    }

    public record StoredDispositionRow(
            UUID id,
            String tenantId,
            UUID cardId,
            int subjectRevision,
            String idempotencyKey,
            String actorId,
            String actorRoles,
            DecisionInboxAction actionType,
            String routedOwningService,
            boolean commercialMutationCreated,
            String comment,
            Instant createdAt) {
    }

    public record StoredTelemetryRow(
            UUID id,
            String tenantId,
            UUID dispositionId,
            UUID cardId,
            String advisoryEvaluationId,
            String dismissalReasonCode,
            String reviewerNote,
            String actorId,
            Instant recordedAt) {
    }

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final TypeReference<List<EvidenceCitation>> CITATION_LIST = new TypeReference<>() {};
    private static final TypeReference<List<RevisionDiffEntry>> DIFF_LIST = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public DecisionInboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.objectMapper = new ObjectMapper();
    }

    private RowMapper<StoredCardRow> cardMapper() {
        return (rs, rowNum) -> new StoredCardRow(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("subject_type"),
                rs.getString("subject_id"),
                rs.getInt("subject_revision"),
                rs.getString("decision_question"),
                rs.getString("business_rule_verdict"),
                rs.getString("business_rule_tier"),
                fromJson(rs.getString("business_rule_reason_codes_json"), STRING_LIST),
                rs.getString("model_recommended_action_id"),
                rs.getBigDecimal("model_confidence"),
                rs.getString("model_id"),
                rs.getString("advisory_evaluation_id"),
                fromJson(rs.getString("evidence_citations_json"), CITATION_LIST),
                fromJson(rs.getString("missing_info_json"), STRING_LIST),
                fromJson(rs.getString("alternatives_json"), STRING_LIST),
                fromJson(rs.getString("revision_diff_json"), DIFF_LIST),
                DecisionCardStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("expires_at")),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("updated_at")));
    }

    private RowMapper<StoredDispositionRow> dispositionMapper() {
        return (rs, rowNum) -> new StoredDispositionRow(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("card_id", UUID.class),
                rs.getInt("subject_revision"),
                rs.getString("idempotency_key"),
                rs.getString("actor_id"),
                rs.getString("actor_roles"),
                DecisionInboxAction.valueOf(rs.getString("action_type")),
                rs.getString("routed_owning_service"),
                rs.getBoolean("commercial_mutation_created"),
                rs.getString("comment"),
                instant(rs.getTimestamp("created_at")));
    }

    private RowMapper<StoredTelemetryRow> telemetryMapper() {
        return (rs, rowNum) -> new StoredTelemetryRow(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("disposition_id", UUID.class),
                rs.getObject("card_id", UUID.class),
                rs.getString("advisory_evaluation_id"),
                rs.getString("dismissal_reason_code"),
                rs.getString("reviewer_note"),
                rs.getString("actor_id"),
                instant(rs.getTimestamp("recorded_at")));
    }

    public void markPriorOpenCardsStale(String tenantId, String subjectType, String subjectId, int newRevision, Instant now) {
        jdbc.update("""
                UPDATE decision_inbox_cards
                   SET status = 'STALE', updated_at = ?
                 WHERE tenant_id = ?
                   AND subject_type = ?
                   AND subject_id = ?
                   AND subject_revision < ?
                   AND status = 'OPEN'
                """, ts(now), tenantId, subjectType, subjectId, newRevision);
    }

    public void insertCard(StoredCardRow row) {
        jdbc.update("""
                INSERT INTO decision_inbox_cards (
                    id, tenant_id, subject_type, subject_id, subject_revision, decision_question,
                    business_rule_verdict, business_rule_tier, business_rule_reason_codes_json,
                    model_recommended_action_id, model_confidence, model_id, advisory_evaluation_id,
                    evidence_citations_json, missing_info_json, alternatives_json, revision_diff_json,
                    status, expires_at, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                row.id(), row.tenantId(), row.subjectType(), row.subjectId(), row.subjectRevision(),
                row.decisionQuestion(), row.businessRuleVerdict(), row.businessRuleTier(),
                toJson(row.businessRuleReasonCodes()), row.modelRecommendedActionId(),
                row.modelConfidence(), row.modelId(), row.advisoryEvaluationId(),
                toJson(row.evidenceCitations()), toJson(row.missingInformation()),
                toJson(row.alternatives()), toJson(row.revisionDiff()),
                row.status().name(), ts(row.expiresAt()), ts(row.createdAt()), ts(row.updatedAt()));
    }

    public Optional<StoredCardRow> findCardById(String tenantId, UUID cardId) {
        return jdbc.query(
                "SELECT * FROM decision_inbox_cards WHERE tenant_id = ? AND id = ?",
                cardMapper(), tenantId, cardId).stream().findFirst();
    }

    public Optional<StoredCardRow> findLatestCardForSubject(String tenantId, String subjectType, String subjectId) {
        return jdbc.query("""
                SELECT * FROM decision_inbox_cards
                 WHERE tenant_id = ? AND subject_type = ? AND subject_id = ?
                 ORDER BY subject_revision DESC
                 LIMIT 1
                """, cardMapper(), tenantId, subjectType, subjectId).stream().findFirst();
    }

    public List<StoredCardRow> listTenantCards(String tenantId) {
        return jdbc.query("""
                SELECT * FROM decision_inbox_cards
                 WHERE tenant_id = ?
                 ORDER BY created_at DESC
                """, cardMapper(), tenantId);
    }

    public void updateCardStatus(String tenantId, UUID cardId, DecisionCardStatus status, Instant now) {
        jdbc.update("""
                UPDATE decision_inbox_cards
                   SET status = ?, updated_at = ?
                 WHERE tenant_id = ? AND id = ?
                """, status.name(), ts(now), tenantId, cardId);
    }

    public Optional<StoredDispositionRow> findDispositionByIdempotencyKey(String tenantId, UUID cardId, String idempotencyKey) {
        return jdbc.query("""
                SELECT * FROM decision_inbox_dispositions
                 WHERE tenant_id = ? AND card_id = ? AND idempotency_key = ?
                """, dispositionMapper(), tenantId, cardId, idempotencyKey).stream().findFirst();
    }

    public Optional<StoredDispositionRow> findDispositionForRevision(String tenantId, UUID cardId, int subjectRevision) {
        return jdbc.query("""
                SELECT * FROM decision_inbox_dispositions
                 WHERE tenant_id = ? AND card_id = ? AND subject_revision = ?
                """, dispositionMapper(), tenantId, cardId, subjectRevision).stream().findFirst();
    }

    public void insertDisposition(StoredDispositionRow row) {
        jdbc.update("""
                INSERT INTO decision_inbox_dispositions (
                    id, tenant_id, card_id, subject_revision, idempotency_key,
                    actor_id, actor_roles, action_type, routed_owning_service,
                    commercial_mutation_created, comment, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                row.id(), row.tenantId(), row.cardId(), row.subjectRevision(), row.idempotencyKey(),
                row.actorId(), row.actorRoles(), row.actionType().name(), row.routedOwningService(),
                row.commercialMutationCreated(), row.comment(), ts(row.createdAt()));
    }

    public void insertDismissalTelemetry(StoredTelemetryRow row) {
        jdbc.update("""
                INSERT INTO decision_dismissal_quality_telemetry (
                    id, tenant_id, disposition_id, card_id, advisory_evaluation_id,
                    dismissal_reason_code, reviewer_note, actor_id, recorded_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                row.id(), row.tenantId(), row.dispositionId(), row.cardId(), row.advisoryEvaluationId(),
                row.dismissalReasonCode(), row.reviewerNote(), row.actorId(), ts(row.recordedAt()));
    }

    public Optional<StoredTelemetryRow> findTelemetryByDispositionId(String tenantId, UUID dispositionId) {
        return jdbc.query("""
                SELECT * FROM decision_dismissal_quality_telemetry
                 WHERE tenant_id = ? AND disposition_id = ?
                """, telemetryMapper(), tenantId, dispositionId).stream().findFirst();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize decision inbox JSON", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> ref) {
        try {
            return objectMapper.readValue(json, ref);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize decision inbox JSON", ex);
        }
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
