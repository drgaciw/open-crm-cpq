-- Manual guarded rollback for V1_18 (DRG-418 sell permissions & retirement records, DRG-419 versioned attribute schemas).
-- Drops trigger, function, indexes, and tables in explicit dependency order within a single transaction,
-- then removes version 1.18 from product.flyway_schema_history.

BEGIN;

SET LOCAL search_path TO product;

DROP INDEX IF EXISTS idx_attribute_schema_releases_tenant_rel;
DROP TABLE IF EXISTS attribute_schema_releases;

DROP TRIGGER IF EXISTS trg_product_retirement_records_immutable ON product_retirement_records;
DROP FUNCTION IF EXISTS product.reject_product_retirement_mutation();
DROP INDEX IF EXISTS idx_product_retirement_records_tenant_sku;
DROP TABLE IF EXISTS product_retirement_records;

DROP INDEX IF EXISTS idx_product_sell_permissions_tenant_product;
DROP TABLE IF EXISTS product_sell_permissions;

DELETE FROM product.flyway_schema_history WHERE version = '1.18';

COMMIT;
