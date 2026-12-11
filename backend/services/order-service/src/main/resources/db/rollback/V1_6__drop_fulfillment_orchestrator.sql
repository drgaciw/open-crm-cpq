-- DATA-DESTRUCTIVE: Manual rollback for V1_6__fulfillment_orchestrator.sql (DRG-466 / BC-08-03).
-- Not on the Flyway location, never run automatically.
-- Drops V1_6 tables, indexes, and order_lines PNR columns in explicit dependency order
-- and removes the 1.6 row from orders.flyway_schema_history, leaving V1_1..V1_5 intact.
BEGIN;
DROP INDEX IF EXISTS orders.idx_fulfillment_step_log_request;
DROP TABLE IF EXISTS orders.fulfillment_step_log;
DROP INDEX IF EXISTS orders.idx_fulfillment_requests_state;
DROP INDEX IF EXISTS orders.idx_fulfillment_requests_order;
DROP TABLE IF EXISTS orders.fulfillment_requests;
ALTER TABLE orders.order_lines
    DROP COLUMN IF EXISTS pnr_step,
    DROP COLUMN IF EXISTS pnr_crossed_at;
DELETE FROM orders.flyway_schema_history WHERE version = '1.6';
COMMIT;
