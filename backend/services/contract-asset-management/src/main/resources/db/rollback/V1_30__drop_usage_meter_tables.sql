-- Manual rollback of V1_30 (DRG-557 / DRG-470). Drops child table before parent table in a single
-- transaction (no cascading drops) and deletes V1_30 from flyway_schema_history for clean re-migration.
BEGIN;

DROP INDEX IF EXISTS idx_usage_records_tenant_sub;
DROP INDEX IF EXISTS idx_usage_records_period_lookup;
DROP TABLE IF EXISTS usage_records;

DROP INDEX IF EXISTS idx_meter_definitions_tenant_code;
DROP TABLE IF EXISTS meter_definitions;

DELETE FROM flyway_schema_history WHERE version = '1.30';

COMMIT;
