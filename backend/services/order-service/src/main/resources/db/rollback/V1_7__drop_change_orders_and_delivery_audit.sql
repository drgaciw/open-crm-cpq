-- DATA-DESTRUCTIVE: Manual rollback for V1_7__change_orders_and_delivery_audit.sql (DRG-467, DRG-468).
-- Not on the Flyway location, never run automatically.
-- Drops V1_7 triggers, function, index, table, and orders.orders columns in explicit dependency order
-- and removes the 1.7 row from orders.flyway_schema_history, leaving V1_1..V1_6 intact.
BEGIN;
DROP TRIGGER IF EXISTS trg_delivery_audit_entries_no_update ON orders.delivery_audit_entries;
DROP TRIGGER IF EXISTS trg_delivery_audit_entries_no_delete ON orders.delivery_audit_entries;
DROP FUNCTION IF EXISTS orders.reject_delivery_audit_entries_mutation();
DROP INDEX IF EXISTS orders.idx_delivery_audit_entries_order;
DROP TABLE IF EXISTS orders.delivery_audit_entries;
DROP INDEX IF EXISTS orders.idx_orders_parent_order_id;
ALTER TABLE orders.orders
    DROP CONSTRAINT IF EXISTS ck_orders_change_action,
    DROP COLUMN IF EXISTS fulfilled_at,
    DROP COLUMN IF EXISTS change_reason,
    DROP COLUMN IF EXISTS change_action,
    DROP COLUMN IF EXISTS parent_order_id;
DELETE FROM orders.flyway_schema_history WHERE version = '1.7';
COMMIT;
