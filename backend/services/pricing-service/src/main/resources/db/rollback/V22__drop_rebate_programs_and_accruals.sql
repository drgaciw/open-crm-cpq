-- Manual rollback for V22__create_rebate_programs_and_accruals.sql (DRG-499).
-- Drops triggers, function, indexes, rebate_accruals (child) and rebate_programs (parent)
-- in explicit dependency order in a single transaction, then removes version 22 from pricing.flyway_schema_history.
BEGIN;

SET LOCAL search_path TO pricing;

DROP TRIGGER IF EXISTS trg_rebate_accruals_no_truncate ON rebate_accruals;
DROP TRIGGER IF EXISTS trg_rebate_accruals_no_update_delete ON rebate_accruals;
DROP FUNCTION IF EXISTS reject_rebate_accrual_mutation();
DROP INDEX IF EXISTS idx_rebate_accruals_tenant_program;
DROP INDEX IF EXISTS idx_rebate_accruals_tenant_partner_currency;
DROP TABLE IF EXISTS rebate_accruals;

DROP INDEX IF EXISTS idx_rebate_programs_tenant_status;
DROP INDEX IF EXISTS idx_rebate_programs_tenant_partner;
DROP TABLE IF EXISTS rebate_programs;

DELETE FROM pricing.flyway_schema_history WHERE version = '22';

COMMIT;
