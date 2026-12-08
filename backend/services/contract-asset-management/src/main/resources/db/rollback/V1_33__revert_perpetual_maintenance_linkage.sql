-- Manual rollback of V1_33 (DRG-556 / DEC-018 perpetual licence + maintenance linkage).
-- Drops trigger, function, partial index, constraints, and columns in dependency order inside
-- a single transaction (no cascading drops) and deletes version 1.33 from flyway_schema_history.
BEGIN;

DROP TRIGGER IF EXISTS trg_contract_lines_validate_perpetual_link ON contract_lines;
DROP FUNCTION IF EXISTS contract_lines_validate_perpetual_link();
DROP INDEX IF EXISTS idx_contract_lines_related_perpetual;

ALTER TABLE contract_lines
    DROP CONSTRAINT IF EXISTS chk_contract_lines_no_self_link,
    DROP CONSTRAINT IF EXISTS chk_contract_lines_maintenance_link,
    DROP CONSTRAINT IF EXISTS chk_contract_lines_is_permanent,
    DROP CONSTRAINT IF EXISTS chk_contract_lines_license_model,
    DROP COLUMN IF EXISTS related_perpetual_line_id,
    DROP COLUMN IF EXISTS is_permanent,
    DROP COLUMN IF EXISTS license_model;

DELETE FROM flyway_schema_history WHERE version = '1.33';

COMMIT;
