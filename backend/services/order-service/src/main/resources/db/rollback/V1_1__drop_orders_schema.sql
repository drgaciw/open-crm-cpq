-- Manual rollback for V1_1__create_orders_schema.sql (DRG-994). Not on the Flyway location, never run automatically.
-- Run only after order-service is stopped and removed: the service refuses to start without its schema.
-- Safe only while the schema holds no business table: DROP SCHEMA without CASCADE fails if a later migration
-- (V1_2 and up) created tables, so roll those back first with their own scripts, newest first, and never use CASCADE here.
-- flyway_schema_history lives in the orders schema (spring.flyway.default-schema) and blocks the drop, so it goes first.
-- It is one transaction: if the schema still holds a business table, the history table is kept too.
BEGIN;
DROP TABLE IF EXISTS orders.flyway_schema_history;
DROP SCHEMA IF EXISTS orders;
COMMIT;
