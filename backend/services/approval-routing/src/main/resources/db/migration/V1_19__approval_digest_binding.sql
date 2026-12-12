-- DRG-1025 (A3 + A8): Bind approval requests to server-derived commercial policy version,
-- lifecycle revision, calculation digest, and per-period evaluated breach snapshot.
-- Strictly additive nullable columns on approval_requests.

ALTER TABLE approval_requests
    ADD COLUMN IF NOT EXISTS policy_version VARCHAR(64),
    ADD COLUMN IF NOT EXISTS lifecycle_revision VARCHAR(64),
    ADD COLUMN IF NOT EXISTS calculation_digest VARCHAR(128),
    ADD COLUMN IF NOT EXISTS evaluated_periods_json TEXT;

CREATE INDEX IF NOT EXISTS idx_approval_requests_tenant_quote_digest
    ON approval_requests (tenant_id, quote_id, calculation_digest)
    WHERE is_deleted = FALSE AND calculation_digest IS NOT NULL;
