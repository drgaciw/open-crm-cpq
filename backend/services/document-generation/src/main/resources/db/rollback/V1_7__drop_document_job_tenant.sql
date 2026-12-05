-- Manual rollback for V1_7__document_job_tenant.sql.
-- Flyway Community does not run this script. Apply it in the document schema, then remove the 1.7 row
-- from flyway_schema_history before a later redeploy of V1_7.
-- Do not drop tenant_id while document-generation code that reads it is deployed.
-- Dropping the column discards the tenant ownership recorded since V1_7.

DROP INDEX IF EXISTS idx_doc_job_tenant_status;
DROP INDEX IF EXISTS idx_doc_job_tenant_quote;
ALTER TABLE document_generation_jobs DROP COLUMN IF EXISTS tenant_id;
