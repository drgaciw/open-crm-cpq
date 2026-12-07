-- DATA-DESTRUCTIVE: Manual rollback for V1_3__create_order_tables.sql (DRG-464 / BC-08-01).
-- Not on the Flyway location, never run automatically.
-- Drops orders.order_lines and orders.orders in dependency order without CASCADE and removes the 1.3 row
-- from orders.flyway_schema_history, leaving V1_1 and V1_2 intact so re-running Flyway recreates V1_3 cleanly.
BEGIN;
DROP TABLE IF EXISTS orders.order_lines;
DROP TABLE IF EXISTS orders.orders;
DELETE FROM orders.flyway_schema_history WHERE version = '1.3';
COMMIT;
