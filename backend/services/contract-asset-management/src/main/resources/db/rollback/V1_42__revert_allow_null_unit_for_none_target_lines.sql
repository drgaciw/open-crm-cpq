-- Manual rollback for V1_42__allow_null_unit_for_none_target_lines.sql (DRG-1020).
-- Precondition: no rows in amendment_document_lines have application_unit_no IS NULL or
-- an UPDATE/REMOVE/SWAP/UPGRADE/DOWNGRADE line with source_accepted_line_uuid IS NULL.

BEGIN;

ALTER TABLE amendment_document_lines
    DROP CONSTRAINT IF EXISTS chk_amendment_line_unit_required_unless_none,
    ALTER COLUMN application_unit_no SET NOT NULL,
    DROP CONSTRAINT IF EXISTS chk_amendment_line_source_required,
    ADD CONSTRAINT chk_amendment_line_source_required CHECK (
        action_code NOT IN ('UPDATE', 'REMOVE', 'SWAP', 'UPGRADE', 'DOWNGRADE')
        OR source_accepted_line_uuid IS NOT NULL
    );

DELETE FROM flyway_schema_history WHERE version = '1.42';

COMMIT;
