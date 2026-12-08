-- Manual rollback of V1_34 (DRG-592 amendment modes & contract precedence + DRG-596 renewal automation settings).
-- Drops trigger, function, tables, index, constraint, and columns in dependency order inside
-- a single transaction (no cascading drops) and deletes version 1.34 from flyway_schema_history.
BEGIN;

DROP TRIGGER IF EXISTS trg_contract_renewal_settings_audit_immutable ON contract_renewal_settings_audit;
DROP FUNCTION IF EXISTS reject_contract_renewal_settings_audit_mutation();
DROP INDEX IF EXISTS idx_contract_renewal_settings_audit_contract;
DROP TABLE IF EXISTS contract_renewal_settings_audit;
DROP TABLE IF EXISTS contract_renewal_settings;

DROP INDEX IF EXISTS idx_contracts_precedence_true;
ALTER TABLE contracts
    DROP COLUMN IF EXISTS precedence_flag;

ALTER TABLE amendment_documents
    DROP CONSTRAINT IF EXISTS chk_amendment_documents_mode,
    DROP COLUMN IF EXISTS amendment_mode;

DELETE FROM flyway_schema_history WHERE version = '1.34';

COMMIT;
