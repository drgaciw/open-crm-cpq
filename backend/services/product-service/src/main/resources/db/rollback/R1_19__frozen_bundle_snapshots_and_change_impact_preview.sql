-- Manual rollback for product-service V1_19__frozen_bundle_snapshots_and_change_impact_preview.sql.
-- Single transaction, explicit reverse drop order, strictly outside db/migration.

BEGIN;

SET LOCAL search_path TO product;

DROP INDEX IF EXISTS idx_release_discrepancies_tenant_rel;
DROP TABLE IF EXISTS release_readiness_discrepancies;

DROP INDEX IF EXISTS idx_product_change_impact_tenant_sku;
DROP TABLE IF EXISTS product_change_impact_previews;

DROP INDEX IF EXISTS idx_bundle_repair_cases_tenant_rel;
DROP TABLE IF EXISTS bundle_structure_repair_cases;

DROP TRIGGER IF EXISTS trg_frozen_bundle_snapshots_immutable ON frozen_bundle_snapshots;
DROP FUNCTION IF EXISTS product.reject_frozen_bundle_snapshot_mutation();
DROP INDEX IF EXISTS idx_frozen_bundle_snapshots_tenant_rel;
DROP TABLE IF EXISTS frozen_bundle_snapshots;

DELETE FROM product.flyway_schema_history WHERE version = '1.19';

COMMIT;
