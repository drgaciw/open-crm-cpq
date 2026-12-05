-- DATA-DESTRUCTIVE: DROP TABLE permanently deletes every retention policy and every legal hold, including
-- active holds. Export crm.legal_hold first and get owner sign-off (G04) before running it on a real database.
-- Exact rollback of V24__retention_policy_and_legal_hold. Not a Flyway migration.
-- db/rollback is outside classpath:db/migration.
-- Does not drop audit_entries, saved_view or any object from V1 through V23.
-- Run in the crm schema. This script does not change flyway_schema_history.

SET search_path TO crm;

DROP TRIGGER IF EXISTS trg_legal_hold_guard_delete ON legal_hold;
DROP TRIGGER IF EXISTS trg_legal_hold_guard_update ON legal_hold;
DROP FUNCTION IF EXISTS guard_legal_hold_mutation();
DROP INDEX IF EXISTS idx_legal_hold_tenant_placed;
DROP INDEX IF EXISTS uq_legal_hold_active;
DROP TABLE IF EXISTS legal_hold;
DROP TABLE IF EXISTS retention_policy;
