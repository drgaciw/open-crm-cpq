-- Manual guarded rollback for V1_45__trueup_excess_only_policy_and_correction_revisions.sql (DRG-1034, DRG-570).
-- Drops triggers, indexes, tables, and trigger function in explicit reverse dependency order within a single transaction,
-- then removes version 1.45 from flyway_schema_history.

BEGIN;

DROP TRIGGER IF EXISTS trg_trueup_a4_review_holds_no_delete ON trueup_a4_review_holds;
DROP TRIGGER IF EXISTS trg_trueup_a4_review_holds_no_update ON trueup_a4_review_holds;
DROP INDEX IF EXISTS idx_trueup_a4_review_holds_tenant_snapshot;
DROP TABLE IF EXISTS trueup_a4_review_holds;

DROP TRIGGER IF EXISTS trg_trueup_a4_assessments_no_delete ON trueup_a4_assessments;
DROP TRIGGER IF EXISTS trg_trueup_a4_assessments_no_update ON trueup_a4_assessments;
DROP INDEX IF EXISTS idx_trueup_a4_assessments_tenant_parent;
DROP INDEX IF EXISTS uq_trueup_a4_one_finalized_per_window;
DROP TABLE IF EXISTS trueup_a4_assessments;

DROP FUNCTION IF EXISTS reject_trueup_a4_mutation();

DELETE FROM flyway_schema_history WHERE version = '1.45';

COMMIT;
