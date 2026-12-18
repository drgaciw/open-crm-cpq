package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Internal peak-only assessment. No client policy, credit issuance or change to legacy billing. */
@Service
@ConditionalOnProperty(name = "opencrm.usage.verified-trueup.enabled", havingValue = "true")
public class VerifiedTrueUpService {
    private final JdbcTemplate db;

    public VerifiedTrueUpService(JdbcTemplate db) {
        this.db = db;
    }

    public enum State { REVIEW, CLOSED, FINALIZED, PROPOSED }
    public record Assessment(State state, UUID id, UUID priorId, BigDecimal peak, BigDecimal threshold,
                             BigDecimal rawExcess, BigDecimal packs, BigDecimal amount, BigDecimal difference) {}

    private static Assessment stop(State state) {
        return new Assessment(state, null, null, null, null, null, null, null, null);
    }

    private record Terms(UUID contract, String subscription, String metric, Instant start, Instant end,
                         String currency, BigDecimal entitlement, TrueUpPolicyRule rule, boolean cliff, UUID prior) {}

    @Transactional
    public Assessment assess(UUID tenant, UUID snapshot, String actor) {
        if (tenant == null || snapshot == null || actor == null || actor.isBlank()) {
            throw new IllegalArgumentException("Tenant, snapshot and actor required");
        }
        List<Terms> terms = db.query("""
                SELECT s.contract_id,s.subscription_id,s.metric_code,s.window_start,s.window_end,t.*
                FROM trueup_meter_snapshots s JOIN verified_trueup_terms t
                  ON s.id=t.snapshot_id AND s.tenant_id=t.tenant_id AND s.content_hash=t.snapshot_hash
                WHERE s.tenant_id=? AND s.id=? AND s.status='FROZEN' AND s.policy_version=t.policy_version::text
                  AND NOT EXISTS (SELECT 1 FROM jsonb_each_text(t.field_sources) f WHERE nullif(btrim(f.value),'') IS NULL)
                FOR UPDATE OF s
                """, (rs, _) -> new Terms(rs.getObject("contract_id", UUID.class), rs.getString("subscription_id"),
                rs.getString("metric_code"), rs.getTimestamp("window_start").toInstant(),
                rs.getTimestamp("window_end").toInstant(), rs.getString("currency"), rs.getBigDecimal("entitlement"),
                new TrueUpPolicyRule(rs.getObject("policy_id", UUID.class), rs.getInt("policy_version"),
                        TrueUpPolicyScope.AGREEMENT, MeasurementAggregation.PEAK, 9, rs.getBigDecimal("tolerance_pct"),
                        rs.getBigDecimal("pack_size"), rs.getBigDecimal("unit_rate"), BackdatingRule.NONE,
                        TrueDownRule.NEVER, OverageRateMode.CONTRACTED, null, null, null, rs.getBoolean("whole_units")),
                "CLIFF".equals(rs.getString("pricing_mode")), rs.getObject("prior_id", UUID.class)), tenant, snapshot);
        if (terms.isEmpty()) return stop(State.REVIEW);
        Terms t = terms.getFirst();
        Assessment existing = lookup(tenant, snapshot);
        if (existing != null) return existing;
        var date = t.end.minusNanos(1).atZone(ZoneOffset.UTC).toLocalDate();
        if (t.start.isBefore(date.minusMonths(t.rule.measurementWindowMonths()).atStartOfDay(ZoneOffset.UTC).toInstant())) {
            return stop(State.REVIEW);
        }
        List<UsageObservation> readings = db.query("""
                SELECT u.id,p.pinned_quantity,u.window_start,u.window_end,u.late_arrival,
                       u.tenant_id=s.tenant_id AND u.contract_id=s.contract_id::text AND u.subscription_id=s.subscription_id
                       AND u.metric_code=s.metric_code AND u.unit_of_measure=t.metric_unit
                       AND u.window_start>=s.window_start AND u.window_end<=s.window_end
                       AND u.reading_status='ATTESTED' AND p.pinned_status='ATTESTED'
                       AND u.payload_digest=p.pinned_digest AND u.quantity=p.pinned_quantity
                       AND NOT EXISTS (SELECT 1 FROM meter_reading_disputes d WHERE d.tenant_id=s.tenant_id
                           AND (d.usage_record_id=u.id OR d.snapshot_id=s.id) AND d.status IN ('OPEN','CREDIT_NOTE_PROPOSED')) ok
                FROM trueup_meter_snapshots s JOIN verified_trueup_terms t ON t.snapshot_id=s.id
                JOIN trueup_meter_snapshot_readings p ON p.snapshot_id=s.id AND p.tenant_id=s.tenant_id
                JOIN usage_records u ON u.id=p.usage_record_id
                WHERE s.tenant_id=? AND s.id=? ORDER BY u.window_start,u.id FOR SHARE OF u,p
                """, (rs, _) -> !rs.getBoolean("ok") ? null : new UsageObservation(rs.getObject("id", UUID.class),
                rs.getBigDecimal("pinned_quantity"), rs.getTimestamp("window_start").toInstant(),
                rs.getTimestamp("window_end").toInstant(), rs.getBoolean("late_arrival")), tenant, snapshot);
        Instant covered = t.start;
        for (UsageObservation reading : readings) {
            if (reading == null || reading.windowStart().isAfter(covered)) return stop(State.REVIEW);
            if (reading.windowEnd().isAfter(covered)) covered = reading.windowEnd();
        }
        if (!covered.equals(t.end)) return stop(State.REVIEW);
        BigDecimal priorAmount = null;
        if (t.prior != null) {
            List<BigDecimal> prior = db.queryForList("""
                    SELECT l.amount FROM verified_trueup_ledger l JOIN verified_trueup_terms a ON a.snapshot_id=l.snapshot_id
                    JOIN verified_trueup_terms b ON b.snapshot_id=?
                    WHERE l.id=? AND l.tenant_id=? AND l.contract_id=? AND l.subscription_id=? AND l.metric_code=?
                      AND l.window_start=? AND l.window_end=? AND l.prior_id IS NULL
                      AND (to_jsonb(a)-ARRAY['snapshot_id','snapshot_hash','prior_id','correction_approval']) =
                          (to_jsonb(b)-ARRAY['snapshot_id','snapshot_hash','prior_id','correction_approval'])
                      AND EXISTS (SELECT 1 FROM trueup_meter_snapshot_readings p JOIN usage_records u ON u.id=p.usage_record_id
                          JOIN trueup_meter_snapshot_readings old ON old.usage_record_id=u.supersedes_record_id
                          WHERE p.snapshot_id=b.snapshot_id AND old.snapshot_id=l.snapshot_id AND old.tenant_id=l.tenant_id)
                      AND NOT EXISTS (
                          SELECT 1 FROM trueup_meter_snapshot_readings old
                          WHERE old.snapshot_id=l.snapshot_id AND NOT EXISTS (
                              SELECT 1 FROM trueup_meter_snapshot_readings p JOIN usage_records u ON p.usage_record_id=u.id
                              WHERE p.snapshot_id=b.snapshot_id AND p.tenant_id=l.tenant_id
                                AND (u.id=old.usage_record_id OR u.supersedes_record_id=old.usage_record_id)))
                      AND (SELECT count(*) FROM trueup_meter_snapshot_readings WHERE snapshot_id=l.snapshot_id)
                        = (SELECT count(*) FROM trueup_meter_snapshot_readings WHERE snapshot_id=b.snapshot_id)
                    FOR UPDATE OF l
                    """, BigDecimal.class, snapshot, t.prior, tenant, t.contract, t.subscription, t.metric,
                    java.sql.Timestamp.from(t.start), java.sql.Timestamp.from(t.end));
            if (prior.isEmpty()) return stop(State.REVIEW);
            priorAmount = prior.getFirst();
        }
        var input = new CapacityTrueUpInput(tenant, t.subscription, t.contract.toString(), t.metric, t.currency,
                t.entitlement, date, readings, List.of(t.rule), false);
        var result = t.cliff ? CapacityTrueUpPolicyCalculator.evaluate(input) : CapacityTrueUpPolicyCalculator.evaluateNewTerms(input);
        BigDecimal amount = result.trueUpAmount();
        db.update("""
                INSERT INTO verified_trueup_ledger(id,tenant_id,snapshot_id,contract_id,subscription_id,metric_code,
                    window_start,window_end,prior_id,peak,threshold,raw_excess,packs,amount,proposed_difference,trace_digest,assessed_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, UUID.randomUUID(), tenant, snapshot, t.contract, t.subscription, t.metric,
                java.sql.Timestamp.from(t.start), java.sql.Timestamp.from(t.end), t.prior, result.measuredUsage(),
                result.toleranceThreshold(), result.rawExceedance(), result.roundedOverageUnits().divide(result.packSize()),
                amount, priorAmount == null ? null : amount.subtract(priorAmount), result.traceDigest(), actor);
        Assessment saved = lookup(tenant, snapshot);
        return saved == null ? stop(State.CLOSED) : saved;
    }

    private Assessment lookup(UUID tenant, UUID snapshot) {
        return db.query("SELECT * FROM verified_trueup_ledger WHERE tenant_id=? AND snapshot_id=?", (rs, _) -> {
            UUID prior = rs.getObject("prior_id", UUID.class);
            return new Assessment(prior == null ? State.FINALIZED : State.PROPOSED, rs.getObject("id", UUID.class),
                    prior, rs.getBigDecimal("peak"), rs.getBigDecimal("threshold"), rs.getBigDecimal("raw_excess"),
                    rs.getBigDecimal("packs"), rs.getBigDecimal("amount"), rs.getBigDecimal("proposed_difference"));
        }, tenant, snapshot).stream().findFirst().orElse(null);
    }
}
