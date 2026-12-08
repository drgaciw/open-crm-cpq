-- Manual rollback of V1_40 (DRG-595 visibility & ownership + DRG-597 work queue side tables).
-- Single transaction, non-cascading drops in dependency order.
BEGIN;

DROP INDEX IF EXISTS idx_amendment_queue_assignments_tenant_due;
DROP TABLE IF EXISTS amendment_queue_assignments;

DROP TRIGGER IF EXISTS trg_contract_ownership_audit_no_truncate ON contract_ownership_audit;
DROP TRIGGER IF EXISTS trg_contract_ownership_audit_no_update_delete ON contract_ownership_audit;
DROP FUNCTION IF EXISTS reject_contract_ownership_audit_mutation();
DROP INDEX IF EXISTS idx_contract_ownership_audit_tenant_contract;
DROP TABLE IF EXISTS contract_ownership_audit;

DROP INDEX IF EXISTS idx_contract_owners_tenant_owner;
DROP TABLE IF EXISTS contract_owners;

DELETE FROM flyway_schema_history WHERE version = '1.40';

COMMIT;
