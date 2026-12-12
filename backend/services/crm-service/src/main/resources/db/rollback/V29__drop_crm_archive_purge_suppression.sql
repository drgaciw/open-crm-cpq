-- DATA-DESTRUCTIVE: drops archive columns, suppression tables, and purge audit table added by V29.
-- Manual explicit-order rollback of V29__crm_archive_purge_suppression.sql. Not a Flyway migration
-- (db/rollback is outside classpath:db/migration). Does not drop or modify any object from V1 through V28.
-- Run with the active schema set to crm.

BEGIN;

DROP INDEX IF EXISTS idx_crm_purge_audit_tenant_at;
DROP TABLE IF EXISTS crm_purge_audit;

DROP INDEX IF EXISTS idx_suppressed_domains_tenant_at;
DROP TABLE IF EXISTS suppressed_domains;

DROP INDEX IF EXISTS idx_suppressed_contacts_tenant_at;
DROP TABLE IF EXISTS suppressed_contacts;

DROP INDEX IF EXISTS idx_deals_archived_at;
DROP INDEX IF EXISTS idx_leads_archived_at;
DROP INDEX IF EXISTS idx_contacts_archived_at;
DROP INDEX IF EXISTS idx_organizations_archived_at;

ALTER TABLE deals
    DROP COLUMN IF EXISTS archived_by,
    DROP COLUMN IF EXISTS archived_at;

ALTER TABLE leads
    DROP COLUMN IF EXISTS archived_by,
    DROP COLUMN IF EXISTS archived_at;

ALTER TABLE contacts
    DROP COLUMN IF EXISTS archived_by,
    DROP COLUMN IF EXISTS archived_at;

ALTER TABLE organizations
    DROP COLUMN IF EXISTS archived_by,
    DROP COLUMN IF EXISTS archived_at;

DELETE FROM flyway_schema_history WHERE version = '29';

COMMIT;
