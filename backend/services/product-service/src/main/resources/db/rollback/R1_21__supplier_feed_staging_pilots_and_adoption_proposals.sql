-- Manual rollback for product-service V1_21__supplier_feed_staging_pilots_and_adoption_proposals.sql.
-- Single transaction, explicit reverse drop order, strictly outside db/migration.

BEGIN;

SET LOCAL search_path TO product;

DROP INDEX IF EXISTS idx_product_adoption_proposals_tenant;
DROP TABLE IF EXISTS product_adoption_review_proposals;

DROP INDEX IF EXISTS idx_product_pilot_enrollments_proposal;
DROP TABLE IF EXISTS product_pilot_enrollments;

DROP INDEX IF EXISTS idx_product_proposals_tenant;
DROP TABLE IF EXISTS product_proposals;

DROP INDEX IF EXISTS idx_supplier_feed_draft_items_batch;
DROP TABLE IF EXISTS supplier_feed_staged_draft_items;

DROP INDEX IF EXISTS idx_supplier_feed_batches_tenant_source;
DROP TABLE IF EXISTS supplier_feed_batches;

DELETE FROM product.flyway_schema_history WHERE version = '1.21';

COMMIT;
