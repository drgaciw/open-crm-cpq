-- Manual guarded rollback for V1_32__quote_revision_advisory_evidence.sql (DRG-312 A3.1..A3.3).

BEGIN;

SET LOCAL search_path TO quote;

DROP INDEX IF EXISTS idx_quote_advisory_evidence_tenant_quote_ver;
DROP TABLE IF EXISTS quote_advisory_evidence;

DELETE FROM flyway_schema_history WHERE version = '1.32';

COMMIT;
