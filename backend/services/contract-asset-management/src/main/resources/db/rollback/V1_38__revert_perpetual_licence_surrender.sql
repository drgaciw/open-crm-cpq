-- Manual rollback for V1_38__add_perpetual_licence_surrender.sql (DRG-574).
-- Not on the Flyway classpath; execute manually only after rolling back application code.
BEGIN;

DROP INDEX IF EXISTS idx_perpetual_licence_surrenders_tenant_contract;
DROP TABLE IF EXISTS perpetual_licence_surrenders;

ALTER TABLE amendment_document_lines
    DROP CONSTRAINT IF EXISTS chk_amendment_line_perpetual_surrender_end_date,
    DROP CONSTRAINT IF EXISTS chk_amendment_line_termination_disposition,
    DROP COLUMN IF EXISTS converted_from_line_ids,
    DROP COLUMN IF EXISTS entitlement_end_date,
    DROP COLUMN IF EXISTS termination_disposition;

DELETE FROM flyway_schema_history WHERE version = '1.38';

COMMIT;
