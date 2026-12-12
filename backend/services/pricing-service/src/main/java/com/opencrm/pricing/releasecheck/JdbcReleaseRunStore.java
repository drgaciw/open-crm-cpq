package com.opencrm.pricing.releasecheck;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class JdbcReleaseRunStore implements ReleaseRunStore {
    private final JdbcTemplate jdbc;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void begin(String tenant, UUID id, String book, String author, String planJson) {
        // Preserve the historical verdict. A superseded run is always on hold when read.
        jdbc.update("""
                UPDATE pricing.release_check_runs SET is_current = FALSE
                WHERE tenant_id = ? AND book = ? AND is_current
                """, tenant, book);
        jdbc.update("""
                INSERT INTO pricing.release_check_runs (tenant_id, run_id, book, author, plan_json)
                VALUES (?, ?, ?, ?, ?)
                """, tenant, id, book, author, planJson);
    }

    @Override
    public boolean complete(String tenant, UUID id, String evidenceJson, String digest, boolean hold) {
        return jdbc.update("""
                UPDATE pricing.release_check_runs
                SET evidence_json = ?, digest = ?, hold = ?, completed_at = NOW()
                WHERE tenant_id = ? AND run_id = ? AND is_current AND completed_at IS NULL
                """, evidenceJson, digest, hold, tenant, id) == 1;
    }

    @Override
    public boolean review(String tenant, UUID id, String digest, String reviewer, String reason) {
        return jdbc.update("""
                UPDATE pricing.release_check_runs
                SET reviewer = ?, reason = ?, reviewed_at = NOW(), hold = FALSE
                WHERE tenant_id = ? AND run_id = ? AND digest = ? AND is_current
                  AND hold AND reviewer IS NULL AND author <> ?
                """, reviewer, reason, tenant, id, digest, reviewer) == 1;
    }

    @Override
    public Optional<Entry> find(String tenant, UUID id) {
        return jdbc.query("""
                SELECT author, plan_json, evidence_json, digest, is_current,
                       (hold OR NOT is_current) AS effective_hold, reviewer, reason
                FROM pricing.release_check_runs WHERE tenant_id = ? AND run_id = ?
                """, (rs, row) -> new Entry(rs.getString("author"), rs.getString("plan_json"),
                rs.getString("evidence_json"), rs.getString("digest"), rs.getBoolean("is_current"),
                rs.getBoolean("effective_hold"), rs.getString("reviewer"), rs.getString("reason")),
                tenant, id).stream().findFirst();
    }
}
