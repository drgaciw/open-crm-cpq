-- Manual rollback for V21__create_commercial_decision_snapshots.sql (DRG-612). Not on the Flyway location,
-- never run automatically. Drops triggers, immutability function, lookup index, and table in dependency order
-- in a single transaction, then removes the version 21 entry from pricing.flyway_schema_history so Flyway
-- can cleanly re-apply V21.
BEGIN;

SET LOCAL search_path TO pricing;

DROP TRIGGER IF EXISTS trg_commercial_decision_snapshots_no_truncate ON commercial_decision_snapshots;
DROP TRIGGER IF EXISTS trg_commercial_decision_snapshots_no_update_delete ON commercial_decision_snapshots;
DROP FUNCTION IF EXISTS reject_commercial_decision_snapshot_mutation();
DROP INDEX IF EXISTS idx_commercial_decision_snapshots_tenant_quote;
DROP TABLE IF EXISTS commercial_decision_snapshots;

DELETE FROM pricing.flyway_schema_history WHERE version = '21';

COMMIT;
