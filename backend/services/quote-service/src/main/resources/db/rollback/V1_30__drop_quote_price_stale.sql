-- Manual rollback for V1_30__quote_price_stale.sql (DRG-996).

BEGIN;

SET LOCAL search_path TO quote;

ALTER TABLE quotes
    DROP COLUMN IF EXISTS price_stale;

DELETE FROM flyway_schema_history WHERE version = '1.30';

COMMIT;
