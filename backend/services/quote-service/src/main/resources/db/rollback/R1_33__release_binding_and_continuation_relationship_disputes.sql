-- Manual guarded rollback for V1_33__release_binding_and_continuation_relationship_disputes.sql (DRG-421, DRG-576, DRG-599).
-- Drops triggers, functions, indexes, and tables in explicit reverse dependency order within a single transaction,
-- then removes version 1.33 from flyway_schema_history.

BEGIN;

SET LOCAL search_path TO quote;

DROP TRIGGER IF EXISTS trg_amendment_mapping_dispute_history_no_delete ON amendment_mapping_dispute_history;
DROP TRIGGER IF EXISTS trg_amendment_mapping_dispute_history_no_update ON amendment_mapping_dispute_history;
DROP FUNCTION IF EXISTS quote.reject_dispute_history_mutation();
DROP INDEX IF EXISTS idx_amendment_mapping_dispute_history_tenant_amendment;
DROP TABLE IF EXISTS amendment_mapping_dispute_history;

DROP INDEX IF EXISTS idx_amendment_mapping_disputes_tenant_amendment;
DROP TABLE IF EXISTS amendment_mapping_disputes;

DROP INDEX IF EXISTS idx_continuation_rel_decisions_tenant_cont;
DROP TABLE IF EXISTS continuation_relationship_decisions;

DROP INDEX IF EXISTS idx_quote_rev_release_bindings_tenant_quote;
DROP TABLE IF EXISTS quote_revision_release_bindings;

DROP TRIGGER IF EXISTS trg_commercial_release_transitions_no_delete ON commercial_release_transitions;
DROP TRIGGER IF EXISTS trg_commercial_release_transitions_no_update ON commercial_release_transitions;
DROP FUNCTION IF EXISTS quote.reject_release_transition_mutation();
DROP INDEX IF EXISTS idx_commercial_release_transitions_tenant_env_created;
DROP TABLE IF EXISTS commercial_release_transitions;

DROP INDEX IF EXISTS idx_commercial_releases_tenant_env_status;
DROP INDEX IF EXISTS uq_commercial_releases_one_active;
DROP TABLE IF EXISTS commercial_releases;

DELETE FROM flyway_schema_history WHERE version = '1.33';

COMMIT;
