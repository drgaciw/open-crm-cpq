-- DATA-DESTRUCTIVE: Manual rollback for V1_8__licence_determination.sql (DRG-495 / BC-15-03).
-- Not on the Flyway location, never run automatically.
-- Drops V1_8 indexes and tables in explicit dependency order and removes the 1.8 row
-- from orders.flyway_schema_history, leaving V1_1..V1_7 intact.
BEGIN;
DROP INDEX IF EXISTS orders.idx_order_licence_determinations_saga;
DROP TABLE IF EXISTS orders.order_licence_determinations;
DROP INDEX IF EXISTS orders.idx_licence_rules_tenant_active;
DROP TABLE IF EXISTS orders.licence_rules;
DELETE FROM orders.flyway_schema_history WHERE version = '1.8';
COMMIT;
