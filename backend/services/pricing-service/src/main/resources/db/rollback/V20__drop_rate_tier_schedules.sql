-- Manual rollback for V20__create_rate_tier_schedules.sql (DRG-337). Not on the Flyway location,
-- never run automatically. Run only after rolling back application versions that map rate_tier_schedules
-- and rate_tiers (ddl-auto=validate requires these tables when the DRG-337 entities are present).
-- Drops child table before parent table in a single transaction without CASCADE, and deletes the V20
-- row from pricing.flyway_schema_history so Flyway can cleanly re-apply V20.
BEGIN;

SET LOCAL search_path TO pricing;

DROP INDEX IF EXISTS idx_rate_tiers_schedule_id;
DROP TABLE IF EXISTS rate_tiers;

DROP INDEX IF EXISTS idx_rate_tier_schedules_tenant_uuid;
DROP INDEX IF EXISTS idx_rate_tier_schedules_lookup;
DROP TABLE IF EXISTS rate_tier_schedules;

DELETE FROM pricing.flyway_schema_history WHERE version = '20';

COMMIT;
