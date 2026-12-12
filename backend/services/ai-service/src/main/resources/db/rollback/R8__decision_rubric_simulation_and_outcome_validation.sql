-- Manual guarded rollback for V8__decision_rubric_simulation_and_outcome_validation.sql (DRG-1072, DRG-1073).
-- Drops triggers, functions, indexes, and tables in explicit reverse dependency order within a single transaction,
-- then removes version 8 from ai.flyway_schema_history.
BEGIN;

DROP TRIGGER IF EXISTS trg_decision_profile_guardrail_events_no_delete ON ai.decision_profile_guardrail_events;
DROP TRIGGER IF EXISTS trg_decision_profile_guardrail_events_no_update ON ai.decision_profile_guardrail_events;
DROP FUNCTION IF EXISTS ai.reject_decision_guardrail_event_mutation();
DROP INDEX IF EXISTS ai.idx_decision_profile_guardrail_events_tenant_profile_created;
DROP TABLE IF EXISTS ai.decision_profile_guardrail_events;

DROP INDEX IF EXISTS ai.idx_decision_outcome_observations_tenant_case;
DROP INDEX IF EXISTS ai.idx_decision_outcome_observations_tenant_usecase_provider;
DROP TABLE IF EXISTS ai.decision_outcome_observations;

DROP TRIGGER IF EXISTS trg_decision_rubric_simulations_no_delete ON ai.decision_rubric_simulations;
DROP TRIGGER IF EXISTS trg_decision_rubric_simulations_no_update ON ai.decision_rubric_simulations;
DROP FUNCTION IF EXISTS ai.reject_decision_simulation_mutation();
DROP INDEX IF EXISTS ai.idx_decision_rubric_simulations_tenant_key_created;
DROP TABLE IF EXISTS ai.decision_rubric_simulations;

DELETE FROM ai.flyway_schema_history WHERE version = '8';

COMMIT;
