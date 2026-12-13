-- Manual rollback for V1_33__pooled_quote_inputs.sql. Disable pooling and archive pins before rollback.
BEGIN;
SET LOCAL search_path TO quote;

DROP TABLE IF EXISTS pool_bundle_catalog;
ALTER TABLE quote_line_items
    DROP COLUMN IF EXISTS service_start,
    DROP COLUMN IF EXISTS service_end_exclusive,
    DROP COLUMN IF EXISTS pool_bundle_id;
ALTER TABLE quotes
    DROP COLUMN IF EXISTS pool_version,
    DROP COLUMN IF EXISTS pool_input_hash;

DELETE FROM flyway_schema_history WHERE version = '1.33';
COMMIT;
