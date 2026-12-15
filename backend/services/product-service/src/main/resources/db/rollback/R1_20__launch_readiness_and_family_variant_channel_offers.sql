-- Manual rollback for product-service V1_20__launch_readiness_and_family_variant_channel_offers.sql.
-- Single transaction, explicit reverse drop order, strictly outside db/migration.

BEGIN;

SET LOCAL search_path TO product;

DROP INDEX IF EXISTS idx_product_channel_offers_search;
DROP TABLE IF EXISTS product_channel_offers;

DROP INDEX IF EXISTS idx_product_sellable_variants_family;
DROP TABLE IF EXISTS product_sellable_variants;

DROP INDEX IF EXISTS idx_product_families_tenant;
DROP TABLE IF EXISTS product_families;

DROP TRIGGER IF EXISTS trg_launch_readiness_verdicts_immutable ON launch_readiness_verdicts;
DROP FUNCTION IF EXISTS product.reject_launch_readiness_verdict_mutation();
DROP INDEX IF EXISTS idx_launch_readiness_verdicts_scope;
DROP TABLE IF EXISTS launch_readiness_verdicts;

DROP TRIGGER IF EXISTS trg_launch_readiness_check_evidence_immutable ON launch_readiness_check_evidence;
DROP FUNCTION IF EXISTS product.reject_launch_readiness_evidence_mutation();
DROP INDEX IF EXISTS idx_launch_readiness_evidence_scope;
DROP TABLE IF EXISTS launch_readiness_check_evidence;

DELETE FROM product.flyway_schema_history WHERE version = '1.20';

COMMIT;
