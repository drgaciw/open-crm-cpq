-- DATA-DESTRUCTIVE: Manual rollback for V1_5__audit_entries.sql (DRG-507 / DEC-030).
-- Not on the Flyway location, never run automatically.
-- Drops the append-only triggers, trigger function, and orders.audit_entries table without CASCADE
-- and removes the 1.5 row from orders.flyway_schema_history, leaving V1_1..V1_4 intact.
BEGIN;
DROP TRIGGER IF EXISTS trg_audit_entries_no_update ON orders.audit_entries;
DROP TRIGGER IF EXISTS trg_audit_entries_no_delete ON orders.audit_entries;
DROP FUNCTION IF EXISTS orders.reject_audit_entries_mutation();
DROP TABLE IF EXISTS orders.audit_entries;
DELETE FROM orders.flyway_schema_history WHERE version = '1.5';
COMMIT;
