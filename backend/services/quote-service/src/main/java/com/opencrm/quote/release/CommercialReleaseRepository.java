package com.opencrm.quote.release;

import com.opencrm.quote.release.CommercialReleaseModels.CommercialReleaseRecord;
import com.opencrm.quote.release.CommercialReleaseModels.QuoteRevisionReleaseBinding;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseStatus;
import com.opencrm.quote.release.CommercialReleaseModels.ReleaseTransitionRecord;
import com.opencrm.quote.release.CommercialReleaseModels.TransitionType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC repository for Flyway V1_34 commercial release tables:
 * {@code quote.commercial_releases}, {@code quote.commercial_release_transitions},
 * and {@code quote.quote_revision_release_bindings}.
 */
@Repository
public class CommercialReleaseRepository {

    private final JdbcTemplate jdbc;

    public CommercialReleaseRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static RowMapper<CommercialReleaseRecord> releaseMapper() {
        return (rs, rowNum) -> new CommercialReleaseRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("environment"),
                rs.getString("release_key"),
                rs.getString("catalog_version"),
                rs.getString("bundle_version"),
                rs.getString("schema_version"),
                rs.getString("rule_version"),
                rs.getString("price_book_version"),
                ReleaseStatus.valueOf(rs.getString("status")),
                rs.getString("author_id"),
                rs.getString("approver_id"),
                rs.getBigDecimal("list_price_multiplier"),
                rs.getString("release_digest_sha256"),
                rs.getString("idempotency_key"),
                instant(rs.getTimestamp("published_at")),
                instant(rs.getTimestamp("activated_at")),
                instant(rs.getTimestamp("retired_at")));
    }

    private static RowMapper<ReleaseTransitionRecord> transitionMapper() {
        return (rs, rowNum) -> new ReleaseTransitionRecord(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("environment"),
                rs.getString("release_key"),
                rs.getString("previous_active_release_key"),
                TransitionType.valueOf(rs.getString("transition_type")),
                rs.getString("actor_id"),
                rs.getString("idempotency_key"),
                instant(rs.getTimestamp("created_at")));
    }

    private static RowMapper<QuoteRevisionReleaseBinding> bindingMapper() {
        return (rs, rowNum) -> new QuoteRevisionReleaseBinding(
                rs.getObject("id", UUID.class),
                rs.getString("tenant_id"),
                rs.getString("quote_number"),
                rs.getInt("revision_number"),
                rs.getString("environment"),
                rs.getString("release_key"),
                rs.getString("catalog_version"),
                rs.getString("bundle_version"),
                rs.getString("schema_version"),
                rs.getString("rule_version"),
                rs.getString("price_book_version"),
                rs.getString("calculation_digest"),
                rs.getBigDecimal("pinned_net_amount"),
                rs.getString("currency"),
                rs.getDate("quote_valid_until").toLocalDate(),
                rs.getDate("price_guarantee_ends_at").toLocalDate(),
                rs.getBoolean("approval_refresh_required"),
                instant(rs.getTimestamp("bound_at")));
    }

    public void insertRelease(CommercialReleaseRecord record) {
        jdbc.update("""
                INSERT INTO quote.commercial_releases (
                    id, tenant_id, environment, release_key, catalog_version, bundle_version,
                    schema_version, rule_version, price_book_version, status, author_id, approver_id,
                    list_price_multiplier, release_digest_sha256, idempotency_key,
                    published_at, activated_at, retired_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                record.id(), record.tenantId(), record.environment(), record.releaseKey(),
                record.catalogVersion(), record.bundleVersion(), record.schemaVersion(),
                record.ruleVersion(), record.priceBookVersion(), record.status().name(),
                record.authorId(), record.approverId(), record.listPriceMultiplier(),
                record.releaseDigestSha256(), record.idempotencyKey(),
                ts(record.publishedAt()), ts(record.activatedAt()), ts(record.retiredAt()));
    }

    public void updateRelease(CommercialReleaseRecord record) {
        jdbc.update("""
                UPDATE quote.commercial_releases
                   SET status = ?,
                       approver_id = ?,
                       activated_at = ?,
                       retired_at = ?
                 WHERE tenant_id = ? AND environment = ? AND release_key = ?
                """,
                record.status().name(), record.approverId(),
                ts(record.activatedAt()), ts(record.retiredAt()),
                record.tenantId(), record.environment(), record.releaseKey());
    }

    public Optional<CommercialReleaseRecord> findRelease(String tenantId, String environment, String releaseKey) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_releases
                 WHERE tenant_id = ? AND environment = ? AND release_key = ?
                """, releaseMapper(), tenantId, environment, releaseKey).stream().findFirst();
    }

    public Optional<CommercialReleaseRecord> findActiveRelease(String tenantId, String environment) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_releases
                 WHERE tenant_id = ? AND environment = ? AND status = 'ACTIVE'
                """, releaseMapper(), tenantId, environment).stream().findFirst();
    }

    public void insertTransition(ReleaseTransitionRecord transition) {
        jdbc.update("""
                INSERT INTO quote.commercial_release_transitions (
                    id, tenant_id, environment, release_key, previous_active_release_key,
                    transition_type, actor_id, idempotency_key, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                transition.id(), transition.tenantId(), transition.environment(),
                transition.releaseKey(), transition.previousActiveReleaseKey(),
                transition.transitionType().name(), transition.actorId(),
                transition.idempotencyKey(), ts(transition.createdAt()));
    }

    public Optional<ReleaseTransitionRecord> findTransitionByIdempotencyKey(
            String tenantId, String environment, String idempotencyKey) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_release_transitions
                 WHERE tenant_id = ? AND environment = ? AND idempotency_key = ?
                """, transitionMapper(), tenantId, environment, idempotencyKey).stream().findFirst();
    }

    public List<ReleaseTransitionRecord> listTransitions(String tenantId, String environment) {
        return jdbc.query("""
                SELECT * FROM quote.commercial_release_transitions
                 WHERE tenant_id = ? AND environment = ?
                 ORDER BY created_at ASC
                """, transitionMapper(), tenantId, environment);
    }

    public void insertBinding(QuoteRevisionReleaseBinding binding) {
        jdbc.update("""
                INSERT INTO quote.quote_revision_release_bindings (
                    id, tenant_id, quote_number, revision_number, environment, release_key,
                    catalog_version, bundle_version, schema_version, rule_version, price_book_version,
                    calculation_digest, pinned_net_amount, currency, quote_valid_until,
                    price_guarantee_ends_at, approval_refresh_required, bound_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                binding.id(), binding.tenantId(), binding.quoteNumber(), binding.revisionNumber(),
                binding.environment(), binding.releaseKey(), binding.catalogVersion(),
                binding.bundleVersion(), binding.schemaVersion(), binding.ruleVersion(),
                binding.priceBookVersion(), binding.calculationDigest(), binding.pinnedNetAmount(),
                binding.currency(), Date.valueOf(binding.quoteValidUntil()),
                Date.valueOf(binding.priceGuaranteeEndsAt()), binding.approvalRefreshRequired(),
                ts(binding.boundAt()));
    }

    public Optional<QuoteRevisionReleaseBinding> findBinding(String tenantId, String quoteNumber, int revisionNumber) {
        return jdbc.query("""
                SELECT * FROM quote.quote_revision_release_bindings
                 WHERE tenant_id = ? AND quote_number = ? AND revision_number = ?
                """, bindingMapper(), tenantId, quoteNumber, revisionNumber).stream().findFirst();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
