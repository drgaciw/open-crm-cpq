-- Manual rollback of V1_16 (DRG-576 + DRG-599 product relationships, eligibility, and dispute audit).
-- Drops trigger, function, indexes, and tables in reverse FK dependency order inside a single transaction
-- (no cascading drops) and deletes version 1.16 from flyway_schema_history.
BEGIN;

SET LOCAL search_path TO product;

DROP TRIGGER IF EXISTS trg_product_rel_dispute_audit_immutable ON product_relationship_dispute_audit;
DROP FUNCTION IF EXISTS product_rel_dispute_audit_reject_change();
DROP INDEX IF EXISTS idx_product_rel_dispute_audit_rel;
DROP TABLE IF EXISTS product_relationship_dispute_audit;

DROP INDEX IF EXISTS idx_product_eligibility_lookup;
DROP TABLE IF EXISTS product_eligibility;

DROP INDEX IF EXISTS idx_product_relationships_lookup;
DROP INDEX IF EXISTS uq_product_relationships_version;
DROP TABLE IF EXISTS product_relationships;

DELETE FROM flyway_schema_history WHERE version = '1.16';

COMMIT;
