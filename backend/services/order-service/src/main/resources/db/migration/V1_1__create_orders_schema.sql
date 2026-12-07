-- =====================================================
-- Flyway Migration V1_1: Baseline of the orders schema
-- =====================================================
-- DRG-994 / BC-08-00. order-service owns exactly one PostgreSQL schema, `orders` (ADR-008, ADR-024, ADR-025 D-02).
-- Flyway itself creates the schema named in spring.flyway.schemas before it runs this file; the statement below
-- states the ownership in the migration and is a no-op there. No business table is created: the saga tables
-- (DRG-505) and the order aggregate (DRG-464) arrive in later migrations, V1_2 and up.
--
-- Rollback: db/rollback/V1_1__drop_orders_schema.sql (manual, never on the Flyway location, never run automatically).
-- =====================================================

CREATE SCHEMA IF NOT EXISTS orders;

COMMENT ON SCHEMA orders IS 'order-service: order orchestration context (ADR-024). Owned by order-service only.';
