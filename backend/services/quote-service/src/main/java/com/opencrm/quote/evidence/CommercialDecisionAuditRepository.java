package com.opencrm.quote.evidence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CapabilityEvidenceBinding;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialAuditStatus;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ExactReuseKey;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.MediaEvidenceRef;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.PricingRuleOutcomeLineage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC repository for Flyway V1_34 append-only {@code quote.commercial_decision_pricing_audits}.
 */
@Repository
public class CommercialDecisionAuditRepository {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<MediaEvidenceRef>> MEDIA_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public CommercialDecisionAuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.objectMapper = new ObjectMapper();
    }

    private RowMapper<CommercialDecisionAuditRecord> mapper() {
        return (rs, rowNum) -> {
            PricingRuleOutcomeLineage lineage = new PricingRuleOutcomeLineage(
                    rs.getString("pricing_calculation_id"),
                    rs.getString("policy_id"),
                    rs.getString("policy_version"),
                    rs.getString("pricing_mode"),
                    fromJson(rs.getString("rules_fired_json"), STRING_LIST),
                    rs.getString("waterfall_trace_digest"),
                    rs.getString("inputs_snapshot_digest"));
            CapabilityEvidenceBinding cap = new CapabilityEvidenceBinding(
                    rs.getString("capability_profile_version"),
                    rs.getString("transport"),
                    rs.getString("account_tier"),
                    rs.getString("requested_model_id"),
                    rs.getString("returned_model_id"),
                    rs.getString("approved_release_id"),
                    rs.getString("observed_release_id"),
                    rs.getBoolean("release_identity_observed"),
                    rs.getString("canonical_evidence_digest"),
                    fromJson(rs.getString("media_evidence_json"), MEDIA_LIST));
            return new CommercialDecisionAuditRecord(
                    rs.getObject("id", UUID.class),
                    rs.getString("tenant_id"),
                    rs.getString("authorized_scope"),
                    rs.getString("subject_type"),
                    rs.getString("subject_id"),
                    rs.getInt("business_revision"),
                    rs.getString("intent"),
                    instant(rs.getTimestamp("effective_time")),
                    rs.getString("correlation_trace_id"),
                    rs.getString("feature_hash"),
                    rs.getString("rubric_version"),
                    rs.getString("rubric_digest"),
                    rs.getString("evaluator_id"),
                    rs.getString("calibration_version"),
                    rs.getString("evaluation_id"),
                    rs.getString("advisory_evaluation_id"),
                    lineage,
                    rs.getString("governance_verdict_id"),
                    rs.getString("authorization_id"),
                    rs.getString("applied_line_id"),
                    cap,
                    CommercialAuditStatus.valueOf(rs.getString("status")),
                    rs.getBoolean("requalification_required"),
                    rs.getString("quarantine_reason"),
                    false,
                    false,
                    rs.getString("recorded_by"),
                    instant(rs.getTimestamp("recorded_at")));
        };
    }

    /** Inserts an append-only row idempotently on {@code (tenant_id, subject_id, business_revision, evaluation_id)}. */
    public int insertIfAbsent(CommercialDecisionAuditRecord r) {
        PricingRuleOutcomeLineage p = r.pricingLineage();
        CapabilityEvidenceBinding c = r.capabilityBinding();
        return jdbc.update("""
                INSERT INTO quote.commercial_decision_pricing_audits (
                    id, tenant_id, authorized_scope, subject_type, subject_id, business_revision,
                    intent, effective_time, correlation_trace_id, feature_hash, rubric_version,
                    rubric_digest, evaluator_id, calibration_version, evaluation_id,
                    advisory_evaluation_id, pricing_calculation_id, policy_id, policy_version,
                    pricing_mode, rules_fired_json, waterfall_trace_digest, inputs_snapshot_digest,
                    governance_verdict_id, authorization_id, applied_line_id,
                    capability_profile_version, transport, account_tier, requested_model_id,
                    returned_model_id, approved_release_id, observed_release_id,
                    release_identity_observed, canonical_evidence_digest, media_evidence_json,
                    status, requalification_required, quarantine_reason, recorded_by, recorded_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb),
                    ?, ?, ?, ?, ?
                ) ON CONFLICT (tenant_id, subject_id, business_revision, evaluation_id) DO NOTHING
                """,
                r.id(), r.tenantId(), r.authorizedScope(), r.subjectType(), r.subjectId(), r.businessRevision(),
                r.intent(), ts(r.effectiveTime()), r.correlationTraceId(), r.featureHash(), r.rubricVersion(),
                r.rubricDigest(), r.evaluatorId(), r.calibrationVersion(), r.evaluationId(),
                r.advisoryEvaluationId(),
                p == null ? null : p.pricingCalculationId(),
                p == null ? null : p.policyId(),
                p == null ? null : p.policyVersion(),
                p == null ? null : p.mode(),
                toJson(p == null ? List.of() : p.rulesFired()),
                p == null ? null : p.waterfallTraceDigest(),
                p == null ? null : p.inputsSnapshotDigest(),
                r.governanceVerdictId(), r.authorizationId(), r.appliedLineId(),
                c.capabilityProfileVersion(), c.transport(), c.accountTier(), c.requestedModelId(),
                c.returnedModelId(), c.approvedReleaseId(), c.observedReleaseId(),
                c.releaseIdentityObserved(), c.canonicalEvidenceDigest(),
                c.mediaEvidence().isEmpty() ? null : toJson(c.mediaEvidence()),
                r.status().name(), r.requalificationRequired(), r.quarantineReason(),
                r.recordedBy(), ts(r.recordedAt()));
    }

    public Optional<CommercialDecisionAuditRecord> findByDedupeKey(
            String tenantId, String subjectId, int businessRevision, String evaluationId) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_decision_pricing_audits
                 WHERE tenant_id = ? AND subject_id = ? AND business_revision = ? AND evaluation_id = ?
                """, mapper(), tenantId, subjectId, businessRevision, evaluationId).stream().findFirst();
    }

    public List<CommercialDecisionAuditRecord> findBySubject(String tenantId, String subjectId) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_decision_pricing_audits
                 WHERE tenant_id = ? AND subject_id = ?
                 ORDER BY business_revision DESC, recorded_at ASC
                """, mapper(), tenantId, subjectId);
    }

    public List<CommercialDecisionAuditRecord> findBySubjectAndRevision(
            String tenantId, String subjectId, int businessRevision) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_decision_pricing_audits
                 WHERE tenant_id = ? AND subject_id = ? AND business_revision = ?
                 ORDER BY recorded_at ASC
                """, mapper(), tenantId, subjectId, businessRevision);
    }

    public Optional<CommercialDecisionAuditRecord> findById(String tenantId, UUID id) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_decision_pricing_audits
                 WHERE tenant_id = ? AND id = ?
                """, mapper(), tenantId, id).stream().findFirst();
    }

    public Optional<CommercialDecisionAuditRecord> findByExactReuseKey(ExactReuseKey k) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_decision_pricing_audits
                 WHERE tenant_id = ?
                   AND authorized_scope = ?
                   AND subject_id = ?
                   AND business_revision = ?
                   AND intent = ?
                   AND effective_time = ?
                   AND feature_hash = ?
                   AND rubric_digest = ?
                   AND evaluator_id = ?
                   AND calibration_version = ?
                   AND status = 'ACTIVE'
                   AND requalification_required = false
                 ORDER BY recorded_at DESC
                 LIMIT 1
                """, mapper(),
                k.tenantId(), k.authorizedScope(), k.subjectId(), k.businessRevision(),
                k.intent(), ts(k.effectiveTime()), k.featureHash(), k.rubricDigest(),
                k.evaluatorId(), k.calibrationVersion()).stream().findFirst();
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type) {
        if (json == null || json.isBlank()) {
            return null;
        }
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
