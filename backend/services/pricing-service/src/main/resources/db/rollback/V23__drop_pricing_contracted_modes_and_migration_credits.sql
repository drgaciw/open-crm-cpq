-- Manual rollback for V23__pricing_contracted_modes_and_migration_credits.sql (DRG-1027/1030/1031).
-- Drops migration_credit_consumptions index and table, reverts added columns and CHECK constraint
-- on contracted_prices in explicit dependency order in a single transaction,
-- then removes version 23 from pricing.flyway_schema_history.
BEGIN;

SET LOCAL search_path TO pricing;

DROP INDEX IF EXISTS idx_migration_credit_consumptions_tenant_source;
DROP TABLE IF EXISTS migration_credit_consumptions;

ALTER TABLE contracted_prices
    DROP CONSTRAINT IF EXISTS ck_contracted_prices_application_mode,
    DROP COLUMN IF EXISTS allowed_adjustments,
    DROP COLUMN IF EXISTS application_mode;

DELETE FROM pricing.flyway_schema_history WHERE version = '23';

COMMIT;
