-- DATA-DESTRUCTIVE: Manual rollback for V1_4__q2r_saga_stabilization.sql (DRG-1018).
-- Not on the Flyway location, never run automatically.
-- Drops V1_4 tables, index, and retry_ready_at column without CASCADE and removes the 1.4 row
-- from orders.flyway_schema_history, leaving V1_1..V1_3 intact so re-running Flyway recreates V1_4 cleanly.
BEGIN;
DROP TABLE IF EXISTS orders.saga_held_replies;
DROP TABLE IF EXISTS orders.order_cancellation_fences;
DROP INDEX IF EXISTS orders.idx_saga_instance_due_retries;
ALTER TABLE orders.saga_instance DROP COLUMN IF EXISTS retry_ready_at;
DELETE FROM orders.flyway_schema_history WHERE version = '1.4';
COMMIT;
