package com.opencrm.contract.usage.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentRecord;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentState;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ReviewHoldReason;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.ReviewHoldRecord;
import com.opencrm.contract.usage.rating.MeasurementAggregation;
import com.opencrm.contract.usage.rating.TrueUpOutcome;
import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC repository for Flyway V1_45 append-only {@code trueup_a4_assessments} and {@code trueup_a4_review_holds}.
 */
@Repository
public class CapacityTrueUpA4Repository {

    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public CapacityTrueUpA4Repository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.objectMapper = new ObjectMapper();
    }

    private RowMapper<A4AssessmentRecord> assessmentMapper() {
        return (rs, rowNum) -> new A4AssessmentRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("snapshot_id", UUID.class),
                rs.getString("snapshot_digest"),
                rs.getObject("contract_id", UUID.class),
                rs.getString("subscription_id"),
                rs.getString("metric_code"),
                instant(rs.getTimestamp("window_start")),
                instant(rs.getTimestamp("window_end")),
                A4AssessmentState.valueOf(rs.getString("state")),
                ReviewHoldReason.NONE,
                false,
                TrueUpOutcome.valueOf(rs.getString("outcome")),
                TrueUpPricingMode.valueOf(rs.getString("pricing_mode")),
                rs.getString("signed_exception_ref"),
                rs.getInt("policy_version"),
                fromJsonMap(rs.getString("field_sources_json")),
                MeasurementAggregation.valueOf(rs.getString("aggregation")),
                rs.getString("rounding_rule"),
                rs.getBigDecimal("entitlement"),
                rs.getBigDecimal("tolerance_pct"),
                rs.getBigDecimal("tolerance_threshold"),
                rs.getBigDecimal("peak"),
                rs.getBigDecimal("raw_excess"),
                rs.getBigDecimal("pack_size"),
                rs.getBigDecimal("billed_packs"),
                rs.getBigDecimal("billed_units"),
                rs.getBigDecimal("unit_rate"),
                rs.getBigDecimal("licence_amount"),
                rs.getBigDecimal("backdating_amount"),
                rs.getBigDecimal("carry_forward_shortfall"),
                rs.getBigDecimal("amount"),
                rs.getString("currency"),
                rs.getObject("parent_assessment_id", UUID.class),
                rs.getString("correction_approval_ref"),
                rs.getBigDecimal("delta_amount"),
                rs.getString("trace_digest"),
                rs.getString("assessed_by"),
                instant(rs.getTimestamp("assessed_at")),
                null,
                null,
                null);
    }

    public void insertAssessment(A4AssessmentRecord r) {
        jdbc.update("""
                INSERT INTO trueup_a4_assessments (
                    id, tenant_id, snapshot_id, snapshot_digest, contract_id, subscription_id, metric_code,
                    window_start, window_end, state, outcome, pricing_mode, signed_exception_ref,
                    policy_version, field_sources_json, aggregation, rounding_rule,
                    entitlement, tolerance_pct, tolerance_threshold, peak, raw_excess, pack_size,
                    billed_packs, billed_units, unit_rate, licence_amount, backdating_amount,
                    carry_forward_shortfall, amount, currency, parent_assessment_id,
                    correction_approval_ref, delta_amount, trace_digest, assessed_by, assessed_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?,
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
                )
                """,
                r.assessmentId(), r.tenantId(), r.snapshotId(), r.snapshotDigest(),
                r.contractId(), r.subscriptionId(), r.metricCode(),
                ts(r.windowStart()), ts(r.windowEnd()),
                r.state().name(), r.outcome().name(), r.pricingMode().name(), r.signedExceptionRef(),
                r.policyVersion(), toJson(r.fieldSources()), r.aggregation().name(), r.roundingRule(),
                r.entitlement(), r.tolerancePct(), r.toleranceThreshold(),
                r.peak(), r.rawExcess(), r.packSize(), r.billedPacks(), r.billedUnits(), r.unitRate(),
                r.licenceAmount(), r.backdatingAmount(), r.carryForwardShortfall(), r.amount(), r.currency(),
                r.parentAssessmentId(), r.correctionApprovalRef(), r.deltaAmount(),
                r.traceDigest(), r.assessedBy(), ts(r.assessedAt()));
    }

    public Optional<A4AssessmentRecord> findBySnapshot(UUID tenantId, UUID snapshotId) {
        return jdbc.query(
                "SELECT * FROM trueup_a4_assessments WHERE tenant_id = ? AND snapshot_id = ?",
                assessmentMapper(), tenantId, snapshotId).stream().findFirst();
    }

    public Optional<A4AssessmentRecord> findById(UUID tenantId, UUID assessmentId) {
        return jdbc.query(
                "SELECT * FROM trueup_a4_assessments WHERE tenant_id = ? AND id = ?",
                assessmentMapper(), tenantId, assessmentId).stream().findFirst();
    }

    public Optional<A4AssessmentRecord> findFinalizedByWindow(
            UUID tenantId, UUID contractId, String subscriptionId, String metricCode,
            Instant windowStart, Instant windowEnd) {
        return jdbc.query("""
                SELECT * FROM trueup_a4_assessments
                 WHERE tenant_id = ? AND contract_id = ? AND subscription_id = ? AND metric_code = ?
                   AND window_start = ? AND window_end = ?
                   AND parent_assessment_id IS NULL AND state = 'FINALIZED'
                """, assessmentMapper(), tenantId, contractId, subscriptionId, metricCode,
                ts(windowStart), ts(windowEnd)).stream().findFirst();
    }

    public List<A4AssessmentRecord> findRevisions(UUID tenantId, UUID parentAssessmentId) {
        return jdbc.query("""
                SELECT * FROM trueup_a4_assessments
                 WHERE tenant_id = ? AND parent_assessment_id = ?
                 ORDER BY assessed_at ASC
                """, assessmentMapper(), tenantId, parentAssessmentId);
    }

    public void insertReviewHold(ReviewHoldRecord hold) {
        jdbc.update("""
                INSERT INTO trueup_a4_review_holds (
                    id, tenant_id, snapshot_id, snapshot_digest, reason_code, detail, actor, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                hold.id(), hold.tenantId(), hold.snapshotId(), hold.snapshotDigest(),
                hold.reasonCode().name(), hold.detail(), hold.actor(), ts(hold.createdAt()));
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj == null ? Map.of() : obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private Map<String, String> fromJsonMap(String json) {
        try {
            return objectMapper.readValue(json, MAP_TYPE);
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
