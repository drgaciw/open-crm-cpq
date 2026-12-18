-- DATA-DESTRUCTIVE: Manual rollback for V1_9__sandbox_fulfillment_checks_and_invoice_reconciliation.sql
-- (DRG-315 A8.2 + DRG-1062 N6-AC1..AC3).
-- Strictly outside db/migration/, never run automatically.
-- Drops V1_9 indexes and tables in explicit reverse order and removes the 1.9 row
-- from orders.flyway_schema_history, leaving V1_1..V1_8 intact.
BEGIN;
DROP INDEX IF EXISTS orders.idx_reconciliation_events_tenant_key;
DROP TABLE IF EXISTS orders.reconciliation_events;
DROP INDEX IF EXISTS orders.idx_fulfillment_handoff_effects_order;
DROP TABLE IF EXISTS orders.fulfillment_handoff_effects;
DROP INDEX IF EXISTS orders.idx_fulfillment_sku_mappings_tenant_active;
DROP TABLE IF EXISTS orders.fulfillment_sku_mappings;
DELETE FROM orders.flyway_schema_history WHERE version = '1.9';
COMMIT;
