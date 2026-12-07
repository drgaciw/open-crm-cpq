-- DRG-951: tenant ownership for document generation jobs. Additive and nullable; no backfill.
-- Rows with a NULL tenant_id are not served to any tenant by the job API.
-- Backfill is a separate, owner-gated data change (G04):
-- docs/plans/drg-951-document-job-tenant-backfill-brief.md
ALTER TABLE document_generation_jobs ADD COLUMN tenant_id VARCHAR(100);

CREATE INDEX idx_doc_job_tenant_quote ON document_generation_jobs(tenant_id, quote_id);
CREATE INDEX idx_doc_job_tenant_status ON document_generation_jobs(tenant_id, status);
