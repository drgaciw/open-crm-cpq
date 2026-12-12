-- Manual rollback for V6__decision_rubrics_and_packages.sql (DRG-1069, DRG-1070, DRG-1071).
-- Drops triggers, function, indexes, child table ai.decision_evaluation_runs, and parent table
-- ai.decision_rubric_versions in explicit dependency order within a single transaction,
-- then removes version 6 from ai.flyway_schema_history.
BEGIN;

DROP TRIGGER IF EXISTS trg_decision_eval_runs_no_truncate ON ai.decision_evaluation_runs;
DROP TRIGGER IF EXISTS trg_decision_eval_runs_no_update_delete ON ai.decision_evaluation_runs;
DROP FUNCTION IF EXISTS ai.reject_decision_run_mutation();
DROP INDEX IF EXISTS ai.idx_decision_eval_runs_tenant_created;
DROP TABLE IF EXISTS ai.decision_evaluation_runs;

DROP INDEX IF EXISTS ai.idx_decision_rubric_tenant_key;
DROP INDEX IF EXISTS ai.uq_decision_rubric_one_active;
DROP TABLE IF EXISTS ai.decision_rubric_versions;

DELETE FROM ai.flyway_schema_history WHERE version = '6';

COMMIT;
