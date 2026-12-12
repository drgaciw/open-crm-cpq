package com.opencrm.ai.decision;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.decision.DecisionModels.CapabilityProfile;
import com.opencrm.ai.decision.DecisionModels.EvaluationRunAuditRow;
import com.opencrm.ai.decision.DecisionModels.RubricDefinition;
import com.opencrm.ai.decision.DecisionModels.RubricStatus;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC repository for {@code ai.decision_rubric_versions} and append-only {@code ai.decision_evaluation_runs} (V6).
 */
@Repository
public class DecisionRubricRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public DecisionRubricRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.objectMapper = new ObjectMapper();
    }

    private RowMapper<RubricVersionRecord> versionMapper() {
        return (rs, rowNum) -> new RubricVersionRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("rubric_key"),
                rs.getInt("version_number"),
                RubricStatus.valueOf(rs.getString("status")),
                rs.getString("author_id"),
                rs.getString("approver_id"),
                rs.getString("package_digest_sha256"),
                fromJson(rs.getString("definition_json"), RubricDefinition.class),
                fromJson(rs.getString("capability_profile_json"), CapabilityProfile.class),
                rs.getString("parent_shared_hard_rules_hash"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("approved_at")),
                instant(rs.getTimestamp("activated_at")),
                instant(rs.getTimestamp("retired_at")));
    }

    public int nextVersionNumber(String tenantId, String rubricKey) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) FROM ai.decision_rubric_versions WHERE tenant_id = ? AND rubric_key = ?",
                Integer.class, tenantId, rubricKey);
        return (max == null ? 0 : max) + 1;
    }

    public void insertVersion(RubricVersionRecord record) {
        jdbc.update("""
                INSERT INTO ai.decision_rubric_versions (
                    id, tenant_id, rubric_key, version_number, status, author_id, approver_id,
                    package_digest_sha256, definition_json, capability_profile_json,
                    parent_shared_hard_rules_hash, created_at, approved_at, activated_at, retired_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, ?, ?, ?)
                """,
                record.id(), record.tenantId(), record.rubricKey(), record.versionNumber(),
                record.status().name(), record.authorId(), record.approverId(),
                record.packageDigestSha256(), toJson(record.definition()), toJson(record.capabilityProfile()),
                record.parentSharedHardRulesHash(),
                ts(record.createdAt()), ts(record.approvedAt()), ts(record.activatedAt()), ts(record.retiredAt()));
    }

    public void updateVersion(RubricVersionRecord record) {
        jdbc.update("""
                UPDATE ai.decision_rubric_versions
                   SET status = ?,
                       approver_id = ?,
                       package_digest_sha256 = ?,
                       definition_json = CAST(? AS jsonb),
                       capability_profile_json = CAST(? AS jsonb),
                       approved_at = ?,
                       activated_at = ?,
                       retired_at = ?
                 WHERE tenant_id = ? AND id = ?
                """,
                record.status().name(), record.approverId(), record.packageDigestSha256(),
                toJson(record.definition()), toJson(record.capabilityProfile()),
                ts(record.approvedAt()), ts(record.activatedAt()), ts(record.retiredAt()),
                record.tenantId(), record.id());
    }

    public Optional<RubricVersionRecord> findById(String tenantId, UUID id) {
        return jdbc.query(
                "SELECT * FROM ai.decision_rubric_versions WHERE tenant_id = ? AND id = ?",
                versionMapper(), tenantId, id).stream().findFirst();
    }

    public Optional<RubricVersionRecord> findByKeyAndVersion(String tenantId, String rubricKey, int versionNumber) {
        return jdbc.query(
                "SELECT * FROM ai.decision_rubric_versions WHERE tenant_id = ? AND rubric_key = ? AND version_number = ?",
                versionMapper(), tenantId, rubricKey, versionNumber).stream().findFirst();
    }

    public Optional<RubricVersionRecord> findActive(String tenantId, String rubricKey) {
        return jdbc.query(
                "SELECT * FROM ai.decision_rubric_versions WHERE tenant_id = ? AND rubric_key = ? AND status = 'ACTIVE'",
                versionMapper(), tenantId, rubricKey).stream().findFirst();
    }

    public List<RubricVersionRecord> listVersions(String tenantId, String rubricKey) {
        return jdbc.query(
                "SELECT * FROM ai.decision_rubric_versions WHERE tenant_id = ? AND rubric_key = ? ORDER BY version_number DESC",
                versionMapper(), tenantId, rubricKey);
    }

    public void appendEvaluationRun(EvaluationRunAuditRow row) {
        jdbc.update("""
                INSERT INTO ai.decision_evaluation_runs (
                    id, tenant_id, rubric_version_id, provider, requested_model, observed_model,
                    criteria_order_json, distribution_json, probability_of_yes, provider_confidence,
                    derived_certainty, confidence_semantics, status, correlation_id,
                    provider_response_id, cost_units, attempt_count, created_at,
                    requested_model_id, returned_model_id, approved_release_id, observed_release_id,
                    release_quarantined, quarantine_reason
                ) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                row.id(), row.tenantId(), row.rubricVersionId(), row.provider(), row.requestedModel(),
                row.observedModel(), row.criteriaOrderJson(), row.distributionJson(),
                row.probabilityOfYes(), row.providerConfidence(), row.derivedCertainty(),
                row.confidenceSemantics().name(), row.status().name(), row.correlationId(),
                row.providerResponseId(), row.costUnits(), row.attemptCount(), ts(row.createdAt()),
                row.requestedModelId(), row.returnedModelId(), row.approvedReleaseId(),
                row.observedReleaseId(), row.releaseQuarantined(), row.quarantineReason());
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize JSON", ex);
        }
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
