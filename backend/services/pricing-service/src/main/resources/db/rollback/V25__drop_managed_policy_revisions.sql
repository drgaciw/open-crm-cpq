-- Manual rollback for V25__create_managed_policy_revisions.sql.
-- Drops the immutability triggers, function, and table, then removes version 25 from flyway history.
BEGIN;

SET LOCAL search_path TO pricing;

DROP TRIGGER IF EXISTS trg_managed_policy_no_truncate ON managed_policy_revisions;
DROP TRIGGER IF EXISTS trg_managed_policy_guard ON managed_policy_revisions;
DROP FUNCTION IF EXISTS reject_managed_policy_mutation();
DROP TABLE IF EXISTS managed_policy_revisions;

DELETE FROM pricing.flyway_schema_history WHERE version = '25';

COMMIT;
