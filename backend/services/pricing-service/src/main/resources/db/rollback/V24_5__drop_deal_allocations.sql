-- Manual only. Disable allocation and archive accepted/reversed decisions before rollback.
BEGIN;
DROP TABLE IF EXISTS pricing.deal_allocations;
DELETE FROM pricing.flyway_schema_history WHERE version = '24.5';
COMMIT;
