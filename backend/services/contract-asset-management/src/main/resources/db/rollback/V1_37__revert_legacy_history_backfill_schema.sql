-- Manual rollback of V1_37 (DRG-566 legacy amendment history backfill schema and SQL functions).
-- Single transaction, non-cascading drops. Refuses safely at SET NOT NULL if any legacy null rows remain.
BEGIN;

DROP FUNCTION IF EXISTS amendment_history_backfill_compensate(uuid);
DROP FUNCTION IF EXISTS amendment_history_backfill_apply(uuid);
DROP FUNCTION IF EXISTS amendment_history_backfill_count(uuid);
DROP FUNCTION IF EXISTS amendment_history_backfill_dry_run(uuid);

ALTER TABLE amendment_documents
    DROP CONSTRAINT IF EXISTS chk_amendment_documents_standard_required_fields;

ALTER TABLE amendment_documents
    ALTER COLUMN current_revision_no SET NOT NULL,
    ALTER COLUMN lifecycle_change_revision SET NOT NULL,
    ALTER COLUMN lifecycle_change_id SET NOT NULL;

DELETE FROM flyway_schema_history WHERE version = '1.37';

COMMIT;
