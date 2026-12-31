package com.opencrm.contract.usage.persistence;

import com.opencrm.contract.usage.rating.TrueUpPricingMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class JdbcStoredTrueUpTermsLookup implements StoredTrueUpTermsLookup {

    private final JdbcTemplate jdbc;

    public JdbcStoredTrueUpTermsLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<StoredTrueUpTerms> findForSnapshot(UUID tenantId, UUID snapshotId) {
        if (tenantId == null || snapshotId == null) {
            return Optional.empty();
        }
        List<StoredTrueUpTerms> rows = jdbc.query("""
                SELECT pricing_mode, signed_exception_ref, snapshot_hash
                FROM verified_trueup_terms
                WHERE tenant_id = ? AND snapshot_id = ?
                """, (rs, _) -> new StoredTrueUpTerms(
                TrueUpPricingMode.valueOf(rs.getString("pricing_mode")),
                rs.getString("signed_exception_ref"),
                rs.getString("snapshot_hash")), tenantId, snapshotId);
        return rows.stream().findFirst();
    }
}
