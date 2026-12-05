-- DRG-420 / BC-01-03: a composed bundle component references a Product by Sku and published catalog version and
-- carries its own min/max cardinality.
--
-- All four columns are nullable together: rows written by the pre-existing add-item route stay valid and unpinned.
-- No backfill (there is no recorded catalog version to infer for them).
--
-- Rollback is manual. Flyway Community does not run undo scripts. Apply in the product schema:
--   ALTER TABLE product_bundle_items DROP CONSTRAINT IF EXISTS chk_product_bundle_items_component_pin;
--   ALTER TABLE product_bundle_items DROP COLUMN IF EXISTS component_sku;
--   ALTER TABLE product_bundle_items DROP COLUMN IF EXISTS catalog_version_id;
--   ALTER TABLE product_bundle_items DROP COLUMN IF EXISTS min_quantity;
--   ALTER TABLE product_bundle_items DROP COLUMN IF EXISTS max_quantity;

SET search_path TO product;

ALTER TABLE product_bundle_items ADD COLUMN component_sku VARCHAR(100);
ALTER TABLE product_bundle_items ADD COLUMN catalog_version_id VARCHAR(36);
ALTER TABLE product_bundle_items ADD COLUMN min_quantity INT;
ALTER TABLE product_bundle_items ADD COLUMN max_quantity INT;

ALTER TABLE product_bundle_items ADD CONSTRAINT chk_product_bundle_items_component_pin CHECK (
    (component_sku IS NULL AND catalog_version_id IS NULL AND min_quantity IS NULL AND max_quantity IS NULL)
    OR (component_sku IS NOT NULL AND catalog_version_id IS NOT NULL
        AND min_quantity IS NOT NULL AND max_quantity IS NOT NULL
        AND min_quantity >= 0 AND quantity >= min_quantity AND quantity <= max_quantity)
);

COMMENT ON COLUMN product_bundle_items.component_sku IS
    'SKU of the component as frozen in catalog_version_id (DRG-420).';
COMMENT ON COLUMN product_bundle_items.catalog_version_id IS
    'catalog_versions.uuid the component SKU is referenced from (DRG-420).';
