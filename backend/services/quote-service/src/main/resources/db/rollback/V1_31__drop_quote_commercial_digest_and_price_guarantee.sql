-- Manual rollback for V1_31__quote_commercial_digest_and_price_guarantee.sql (DRG-996).

BEGIN;

SET LOCAL search_path TO quote;

ALTER TABLE quotes
    DROP COLUMN IF EXISTS commercial_dependency_digest,
    DROP COLUMN IF EXISTS price_guarantee_end_date;

DELETE FROM flyway_schema_history WHERE version = '1.31';

COMMIT;
