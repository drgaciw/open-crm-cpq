-- Manual rollback of V1_36 (DRG-554 co-termination snapshot columns + DRG-572 service period columns).
-- Drops constraints and columns inside a single transaction (no cascading drops) and deletes
-- version 1.36 from flyway_schema_history.
BEGIN;

ALTER TABLE amendment_document_lines
    DROP CONSTRAINT IF EXISTS chk_amendment_line_early_service_period_onetime,
    DROP CONSTRAINT IF EXISTS chk_amendment_line_service_period_pair,
    DROP COLUMN IF EXISTS service_period_end,
    DROP COLUMN IF EXISTS service_period_start;

ALTER TABLE amendment_documents
    DROP CONSTRAINT IF EXISTS chk_amendment_documents_co_term_rate_policy,
    DROP CONSTRAINT IF EXISTS chk_amendment_documents_co_term_mode,
    DROP COLUMN IF EXISTS co_term_rate_policy,
    DROP COLUMN IF EXISTS co_term_policy_version,
    DROP COLUMN IF EXISTS co_term_anchor_agreement_id,
    DROP COLUMN IF EXISTS co_term_anchor_date,
    DROP COLUMN IF EXISTS co_term_mode;

DELETE FROM flyway_schema_history WHERE version = '1.36';

COMMIT;
