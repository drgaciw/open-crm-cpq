package com.opencrm.quote.evidence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DRG-312 (V1_32, A3.1..A3.3): JDBC repository for {@code quote.quote_advisory_evidence}.
 * All queries are strictly scoped by {@code (tenant_id, quote_id, quote_version)}.
 */
@Repository
public class QuoteAdvisoryEvidenceRepository {

    private final JdbcTemplate jdbc;

    public QuoteAdvisoryEvidenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static RowMapper<QuoteAdvisoryEvidenceRecord> mapper() {
        return (rs, rowNum) -> new QuoteAdvisoryEvidenceRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getObject("quote_id", UUID.class),
                rs.getInt("quote_version"),
                rs.getString("trace_id"),
                rs.getString("advisory_evaluation_id"),
                rs.getString("pricing_calculation_id"),
                rs.getString("policy_verdict_id"),
                rs.getString("authorized_action_id"),
                rs.getString("rubric_version"),
                rs.getString("rubric_digest"),
                rs.getString("feature_hash"),
                rs.getString("evaluator_version"),
                rs.getString("calibration_version"),
                rs.getString("capability_profile_version"),
                rs.getString("requested_model_id"),
                rs.getString("returned_model_id"),
                rs.getString("approved_release_id"),
                rs.getString("observed_release_id"),
                rs.getString("canonical_evidence_digest"),
                AdvisoryEvidenceStatus.valueOf(rs.getString("status")),
                rs.getString("payload_json"),
                instant(rs.getTimestamp("recorded_at")));
    }

    public void insert(QuoteAdvisoryEvidenceRecord record) {
        jdbc.update("""
                INSERT INTO quote.quote_advisory_evidence (
                    id, tenant_id, quote_id, quote_version, trace_id, advisory_evaluation_id,
                    pricing_calculation_id, policy_verdict_id, authorized_action_id,
                    rubric_version, rubric_digest, feature_hash, evaluator_version,
                    calibration_version, capability_profile_version, requested_model_id,
                    returned_model_id, approved_release_id, observed_release_id,
                    canonical_evidence_digest, status, payload_json, recorded_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                record.id(), record.tenantId(), record.quoteId(), record.quoteVersion(),
                record.traceId(), record.advisoryEvaluationId(),
                record.pricingCalculationId(), record.policyVerdictId(), record.authorizedActionId(),
                record.rubricVersion(), record.rubricDigest(), record.featureHash(),
                record.evaluatorVersion(), record.calibrationVersion(), record.capabilityProfileVersion(),
                record.requestedModelId(), record.returnedModelId(), record.approvedReleaseId(),
                record.observedReleaseId(), record.canonicalEvidenceDigest(),
                record.status().name(), record.payloadJson(), ts(record.recordedAt()));
    }

    /**
     * Returns ALL advisory evidence rows for a quote revision in chronological order,
     * including {@code CURRENT}, {@code STALE}, {@code SUPERSEDED}, and {@code QUARANTINED}.
     */
    public List<QuoteAdvisoryEvidenceRecord> findByRevision(String tenantId, UUID quoteUuid, int quoteVersion) {
        return jdbc.query("""
                SELECT * FROM quote.quote_advisory_evidence
                WHERE tenant_id = ?
                  AND quote_id = ?
                  AND quote_version = ?
                ORDER BY recorded_at ASC, id ASC
                """, mapper(), tenantId, quoteUuid, quoteVersion);
    }

    /**
     * A3.1: Looks up a reusable {@code CURRENT} advisory record matching ALL 8 binding coordinates.
     * Never matches across different quotes, revisions, rubrics, feature hashes, evaluators, calibrations, or tenants.
     */
    public Optional<QuoteAdvisoryEvidenceRecord> findReusableExactMatch(
            String tenantId,
            UUID quoteUuid,
            int quoteVersion,
            String rubricVersion,
            String rubricDigest,
            String featureHash,
            String evaluatorVersion,
            String calibrationVersion) {
        return jdbc.query("""
                SELECT * FROM quote.quote_advisory_evidence
                WHERE tenant_id = ?
                  AND quote_id = ?
                  AND quote_version = ?
                  AND rubric_version = ?
                  AND rubric_digest = ?
                  AND feature_hash = ?
                  AND evaluator_version = ?
                  AND ((? IS NULL AND calibration_version IS NULL) OR calibration_version = ?)
                  AND status = 'CURRENT'
                ORDER BY recorded_at DESC
                LIMIT 1
                """, mapper(), tenantId, quoteUuid, quoteVersion, rubricVersion, rubricDigest,
                featureHash, evaluatorVersion, calibrationVersion, calibrationVersion).stream().findFirst();
    }

    public void markStatus(String tenantId, UUID id, AdvisoryEvidenceStatus status) {
        jdbc.update("""
                UPDATE quote.quote_advisory_evidence
                   SET status = ?
                 WHERE tenant_id = ? AND id = ?
                """, status.name(), tenantId, id);
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
