-- Manual guarded rollback for V7__agent_spend_reservations_and_release_quarantine.sql (DRG-511, DRG-523, A3.4).
-- Drops release-quarantine columns on ai.decision_evaluation_runs, drops index and table ai.agent_spend_reservations
-- in explicit dependency order within a single transaction, then removes version 7 from ai.flyway_schema_history.
BEGIN;

ALTER TABLE ai.decision_evaluation_runs
    DROP COLUMN IF EXISTS quarantine_reason,
    DROP COLUMN IF EXISTS release_quarantined,
    DROP COLUMN IF EXISTS observed_release_id,
    DROP COLUMN IF EXISTS approved_release_id,
    DROP COLUMN IF EXISTS returned_model_id,
    DROP COLUMN IF EXISTS requested_model_id;

DROP INDEX IF EXISTS ai.idx_agent_spend_reservations_tenant_status_created;
DROP TABLE IF EXISTS ai.agent_spend_reservations;

DELETE FROM ai.flyway_schema_history WHERE version = '7';

COMMIT;
