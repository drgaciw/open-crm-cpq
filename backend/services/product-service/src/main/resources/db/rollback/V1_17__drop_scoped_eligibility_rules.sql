-- Manual rollback of V1_17 (DRG-422 catalog scoped eligibility rules).
-- Drops index and table inside a single transaction without cascading drops
-- and removes version 1.17 from product.flyway_schema_history.
BEGIN;

SET LOCAL search_path TO product;

DROP INDEX IF EXISTS idx_scoped_eligibility_rules_lookup;
DROP TABLE IF EXISTS scoped_eligibility_rules;

DELETE FROM product.flyway_schema_history WHERE version = '1.17';

COMMIT;
