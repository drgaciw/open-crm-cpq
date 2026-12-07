-- Manual rollback for V1_2__create_saga_tables.sql (DRG-505). Not on the Flyway location, never run automatically.
-- Run only after stopping order-service (or disabling saga orchestration).
-- Drops the saga, inbox and outbox tables in dependency order and removes the 1.2 row from flyway_schema_history,
-- leaving the baseline orders schema (V1_1) intact so V1_1__drop_orders_schema.sql or re-running V1_2 works cleanly.
BEGIN;
DROP TABLE IF EXISTS orders.saga_step_log;
DROP TABLE IF EXISTS orders.saga_instance;
DROP TABLE IF EXISTS orders.processed_events;
DROP TABLE IF EXISTS orders.outbox_events;
DELETE FROM orders.flyway_schema_history WHERE version = '1.2';
COMMIT;
