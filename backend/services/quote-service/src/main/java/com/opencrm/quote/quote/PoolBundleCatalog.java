package com.opencrm.quote.quote;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PoolBundleCatalog {
    private final JdbcTemplate jdbc;

    void replace(String tenant, String bundle, java.time.Instant composedAt, String skus) {
        // Full-state replacement. A replay or out-of-order delivery cannot resurrect removed components.
        jdbc.update("""
                INSERT INTO quote.pool_bundle_catalog (tenant_id, bundle_id, composed_at, component_skus)
                VALUES (?, ?, ?, CAST(? AS jsonb))
                ON CONFLICT (tenant_id, bundle_id) DO UPDATE
                SET composed_at = EXCLUDED.composed_at, component_skus = EXCLUDED.component_skus
                WHERE EXCLUDED.composed_at > pool_bundle_catalog.composed_at
                """, tenant, bundle, java.sql.Timestamp.from(composedAt), skus);
    }

    boolean contains(String tenant, String bundle, String sku) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM quote.pool_bundle_catalog
                    WHERE tenant_id = ? AND bundle_id = ? AND jsonb_exists(component_skus, ?))
                """, Boolean.class, tenant, bundle, sku));
    }
}
