-- Manual rollback for V1_48__pin_attested_frozen_trueup_snapshots.sql.
BEGIN;

LOCK TABLE capacity_trueup_assessments, amendment_documents IN ACCESS EXCLUSIVE MODE;

ALTER TABLE amendment_documents
    DROP CONSTRAINT IF EXISTS chk_amendment_trueup_snapshot_pin_pair,
    DROP CONSTRAINT IF EXISTS chk_amendment_trueup_snapshot_hash_hex,
    DROP COLUMN IF EXISTS trueup_snapshot_content_hash,
    DROP COLUMN IF EXISTS trueup_snapshot_id;

DROP INDEX IF EXISTS idx_trueup_assessment_parent;
DROP INDEX IF EXISTS uq_trueup_assessment_snapshot;

ALTER TABLE capacity_trueup_assessments
    DROP CONSTRAINT IF EXISTS chk_trueup_correction_pair,
    DROP CONSTRAINT IF EXISTS chk_trueup_window_pair,
    DROP CONSTRAINT IF EXISTS chk_trueup_snapshot_pin_pair,
    DROP CONSTRAINT IF EXISTS chk_trueup_snapshot_hash_hex,
    DROP COLUMN IF EXISTS delta_amount,
    DROP COLUMN IF EXISTS correction_approval_ref,
    DROP COLUMN IF EXISTS parent_assessment_id,
    DROP COLUMN IF EXISTS window_end,
    DROP COLUMN IF EXISTS window_start,
    DROP COLUMN IF EXISTS snapshot_content_hash,
    DROP COLUMN IF EXISTS snapshot_id;

DELETE FROM flyway_schema_history
WHERE version = '1.48' AND script = 'V1_48__pin_attested_frozen_trueup_snapshots.sql';

COMMIT;
