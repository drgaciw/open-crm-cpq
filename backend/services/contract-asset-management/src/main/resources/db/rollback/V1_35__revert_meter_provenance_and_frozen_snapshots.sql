-- Manual rollback of V1_35 (DRG-570 meter reading provenance and frozen true-up snapshots).
-- Drops triggers, functions, indexes, tables, constraints, and columns in reverse FK order inside
-- a single transaction (no cascading drops) and deletes version 1.35 from flyway_schema_history.
BEGIN;

DROP INDEX IF EXISTS idx_meter_reading_disputes_snapshot;
DROP INDEX IF EXISTS idx_meter_reading_disputes_record;
DROP TABLE IF EXISTS meter_reading_disputes;

DROP TRIGGER IF EXISTS trg_trueup_snapshot_readings_frozen_immutable ON trueup_meter_snapshot_readings;
DROP FUNCTION IF EXISTS reject_frozen_snapshot_reading_mutation();
DROP INDEX IF EXISTS idx_trueup_snapshot_readings_usage_record;
DROP TABLE IF EXISTS trueup_meter_snapshot_readings;

DROP TRIGGER IF EXISTS trg_trueup_meter_snapshots_frozen_immutable ON trueup_meter_snapshots;
DROP FUNCTION IF EXISTS reject_frozen_trueup_snapshot_mutation();
DROP INDEX IF EXISTS idx_trueup_meter_snapshots_tenant_sub;
DROP TABLE IF EXISTS trueup_meter_snapshots;

ALTER TABLE usage_records
    DROP CONSTRAINT IF EXISTS chk_usage_records_no_self_supersede,
    DROP CONSTRAINT IF EXISTS chk_usage_records_attestation_fields,
    DROP CONSTRAINT IF EXISTS chk_usage_records_source_kind,
    DROP CONSTRAINT IF EXISTS chk_usage_records_reading_status,
    DROP COLUMN IF EXISTS supersedes_record_id,
    DROP COLUMN IF EXISTS attestation_method,
    DROP COLUMN IF EXISTS attested_at,
    DROP COLUMN IF EXISTS attested_by,
    DROP COLUMN IF EXISTS source_kind,
    DROP COLUMN IF EXISTS reading_status;

DELETE FROM flyway_schema_history WHERE version = '1.35';

COMMIT;
