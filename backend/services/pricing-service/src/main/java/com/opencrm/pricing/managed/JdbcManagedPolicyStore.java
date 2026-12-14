package com.opencrm.pricing.managed;

import com.opencrm.common.exception.BusinessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.Date;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

@Repository
class JdbcManagedPolicyStore implements ManagedPolicyStore {

    private static final String COLUMNS =
            "id, tenant_id, policy_key, version, status, definition_json, digest, author, approver";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;
    private final RowMapper<ManagedPolicyRow> rows;

    JdbcManagedPolicyStore(JdbcTemplate jdbc, ObjectMapper json, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.transactions = new TransactionTemplate(transactions);
        this.rows = (rs, rowNum) -> new ManagedPolicyRow(
                rs.getLong("id"),
                rs.getString("tenant_id"),
                rs.getString("policy_key"),
                rs.getInt("version"),
                rs.getString("status"),
                json.readValue(String.valueOf(rs.getObject("definition_json")), PolicyDefinition.class),
                rs.getString("digest"),
                rs.getString("author"),
                rs.getString("approver"));
    }

    @Override
    public ManagedPolicyRow createDraft(String tenantId, String author, String policyKey, PolicyDefinition definition,
                                        String digest) {
        return locked(tenantId, policyKey, () -> insert(tenantId, author, policyKey, definition, digest));
    }

    @Override
    public Optional<ManagedPolicyRow> find(String tenantId, long id) {
        List<ManagedPolicyRow> found = jdbc.query(
                "SELECT " + COLUMNS + " FROM managed_policy_revisions WHERE tenant_id = ? AND id = ?",
                rows, tenantId, id);
        return found.stream().findFirst();
    }

    @Override
    public List<ManagedPolicyRow> history(String tenantId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM managed_policy_revisions WHERE tenant_id = ? "
                        + "ORDER BY policy_key, version DESC",
                rows, tenantId);
    }

    @Override
    public Optional<ManagedPolicyRow> transition(String tenantId, long id, String expectedStatus, String nextStatus,
                                                 String digest, String approver) {
        try {
            ManagedPolicyRow updated = jdbc.queryForObject(
                    "UPDATE managed_policy_revisions SET status = ?, approver = COALESCE(?, approver) "
                            + "WHERE tenant_id = ? AND id = ? AND status = ? AND digest = ? "
                            + "RETURNING " + COLUMNS,
                    rows, nextStatus, approver, tenantId, id, expectedStatus, digest);
            return Optional.ofNullable(updated);
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    @Override
    public List<ManagedPolicyRow> published(String tenantId) {
        return jdbc.query(
                "SELECT " + COLUMNS + " FROM managed_policy_revisions WHERE tenant_id = ? AND status = 'PUBLISHED'",
                rows, tenantId);
    }

    @Override
    public <T> T locked(String tenantId, String policyKey, Supplier<T> work) {
        return transactions.execute(status -> {
            // Different families can compete for the same pricing scope. Serialize across the tenant.
            RowCallbackHandler ignored = result -> {
            };
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", ignored, tenantId);
            jdbc.query(
                    "SELECT id FROM managed_policy_revisions WHERE tenant_id = ? AND policy_key = ? FOR UPDATE",
                    ignored, tenantId, policyKey);
            return work.get();
        });
    }

    @Override
    public void saveComparison(ManagedPolicyRow revision, Comparison comparison) {
        jdbc.update("""
                INSERT INTO managed_policy_comparisons (revision_id, tenant_id, token, baseline, completed_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (revision_id) DO UPDATE SET token = EXCLUDED.token, baseline = EXCLUDED.baseline,
                    completed_at = EXCLUDED.completed_at
                """, revision.id(), revision.tenantId(), comparison.token(), comparison.baseline(),
                comparison.completedAt() == null ? null : java.sql.Timestamp.from(comparison.completedAt()));
    }

    @Override
    public Optional<Comparison> comparison(ManagedPolicyRow revision) {
        return jdbc.query("""
                SELECT token, baseline, completed_at FROM managed_policy_comparisons
                WHERE revision_id = ? AND tenant_id = ?
                """, (rs, n) -> {
                    java.sql.Timestamp time = rs.getTimestamp("completed_at");
                    return new Comparison(rs.getString("token"), rs.getString("baseline"),
                            time == null ? null : time.toInstant());
                }, revision.id(), revision.tenantId()).stream().findFirst();
    }

    private ManagedPolicyRow insert(String tenantId, String author, String policyKey, PolicyDefinition definition,
                                    String digest) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version), 0) FROM managed_policy_revisions WHERE tenant_id = ? AND policy_key = ?",
                Integer.class, tenantId, policyKey);
        int version = (max == null ? 0 : max) + 1;
        String payload = json.writeValueAsString(definition);
        try {
            ManagedPolicyRow created = jdbc.queryForObject(
                    "INSERT INTO managed_policy_revisions "
                            + "(tenant_id, policy_key, version, status, definition_json, digest, author, "
                            + "effective_date, expiration_date, region, segment, deal_type) "
                            + "VALUES (?, ?, ?, 'DRAFT', CAST(? AS jsonb), ?, ?, ?, ?, ?, ?, ?) "
                            + "RETURNING " + COLUMNS,
                    rows,
                    tenantId,
                    policyKey,
                    version,
                    payload,
                    digest,
                    author,
                    Date.valueOf(definition.effectiveDate()),
                    definition.expirationDate() == null ? null : Date.valueOf(definition.expirationDate()),
                    ManagedPolicyScope.normalize(definition.region()),
                    ManagedPolicyScope.normalize(definition.segment()),
                    ManagedPolicyScope.normalize(definition.dealType()));
            jdbc.update(
                    "UPDATE managed_policy_revisions SET status = 'SUPERSEDED' "
                            + "WHERE tenant_id = ? AND policy_key = ? AND id <> ? AND status IN ('SUBMITTED', 'APPROVED')",
                    tenantId, policyKey, created.id());
            return created;
        } catch (DataIntegrityViolationException ex) {
            throw new BusinessException("Revision was updated concurrently",
                    org.springframework.http.HttpStatus.CONFLICT, PolicyRegistry.CONCURRENT_REVISION);
        }
    }
}
