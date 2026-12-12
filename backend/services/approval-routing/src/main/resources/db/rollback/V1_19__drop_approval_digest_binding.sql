-- Manual guarded rollback for V1_19 (DRG-1025). Not a Flyway migration.
-- Run strictly before any consumer relies on digest-bound approval metadata.

BEGIN;

DROP INDEX IF EXISTS idx_approval_requests_tenant_quote_digest;

ALTER TABLE approval_requests
    DROP COLUMN IF EXISTS evaluated_periods_json,
    DROP COLUMN IF EXISTS calculation_digest,
    DROP COLUMN IF EXISTS lifecycle_revision,
    DROP COLUMN IF EXISTS policy_version;

DELETE FROM flyway_schema_history WHERE version = '1.19';

COMMIT;
