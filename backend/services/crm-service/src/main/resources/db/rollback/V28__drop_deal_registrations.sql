-- DATA-DESTRUCTIVE: drops deal_registrations and all recorded partner deal registrations.
-- Manual explicit-order rollback of V28__deal_registrations.sql. Not a Flyway migration
-- (db/rollback is outside classpath:db/migration). Does not drop or modify any object from V1 through V27.
-- Run with the active schema set to crm.

BEGIN;

DROP INDEX IF EXISTS idx_deal_registrations_tenant_status;
DROP INDEX IF EXISTS idx_deal_registrations_tenant_account_status;
DROP TABLE IF EXISTS deal_registrations;
DELETE FROM flyway_schema_history WHERE version = '28';

COMMIT;
