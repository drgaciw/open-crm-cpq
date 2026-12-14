BEGIN;
DROP TABLE IF EXISTS pricing.managed_policy_comparisons;
DELETE FROM pricing.flyway_schema_history WHERE version = '26';
COMMIT;
