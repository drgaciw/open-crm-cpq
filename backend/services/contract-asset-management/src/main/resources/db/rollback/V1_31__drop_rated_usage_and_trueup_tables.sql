-- Manual rollback of V1_31 (DRG-471 / DRG-569 / BC-20-01 audit_entries).
-- Drops triggers, function, indexes, and tables in dependency order in a single transaction
-- (no cascading drops) and removes version 1.31 from flyway_schema_history for clean re-migration.
BEGIN;

DROP TRIGGER IF EXISTS trg_audit_entries_no_delete ON audit_entries;
DROP TRIGGER IF EXISTS trg_audit_entries_no_update ON audit_entries;
DROP FUNCTION IF EXISTS reject_audit_entries_mutation();

DROP INDEX IF EXISTS idx_audit_entries_occurred_at;
DROP INDEX IF EXISTS idx_audit_entries_principal;
DROP INDEX IF EXISTS idx_audit_entries_aggregate;
DROP INDEX IF EXISTS idx_audit_entries_tenant;
DROP TABLE IF EXISTS audit_entries;

DROP INDEX IF EXISTS idx_trueup_assessments_tenant_sub;
DROP TABLE IF EXISTS capacity_trueup_assessments;

DROP INDEX IF EXISTS idx_rated_usage_periods_tenant_sub;
DROP TABLE IF EXISTS rated_usage_periods;

DELETE FROM flyway_schema_history WHERE version = '1.31';

COMMIT;
