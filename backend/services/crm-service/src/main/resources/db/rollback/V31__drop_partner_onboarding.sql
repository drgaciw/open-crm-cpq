-- DATA-DESTRUCTIVE: drops partner_account_scopes and partner_accounts.
-- Manual explicit-order rollback of V31__partner_onboarding.sql. Not a Flyway migration
-- (db/rollback is outside classpath:db/migration). Does not drop or modify any object from V1 through V30.
-- Run with the active schema set to crm.

BEGIN;

DROP INDEX IF EXISTS idx_partner_account_scopes_tenant_customer;
DROP INDEX IF EXISTS idx_partner_account_scopes_tenant_partner;
DROP TABLE IF EXISTS partner_account_scopes;
DROP INDEX IF EXISTS idx_partner_accounts_tenant_status;
DROP TABLE IF EXISTS partner_accounts;
DELETE FROM flyway_schema_history WHERE version = '31';

COMMIT;
