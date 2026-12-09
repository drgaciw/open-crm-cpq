-- DRG-1020: Preserve ApplyTargetType.NONE amendment document lines in amendment_document_lines
-- without creating synthetic executable rows in amendment_application_units (OQ-565-12).
-- PostgreSQL MATCH SIMPLE composite FK (document_id, application_unit_no) permits NULL while
-- the CHECK constraint continues to require a non-null unit reference for all executable target types.
-- Also exempt ApplyTargetType.NONE lines (e.g., contract-level TERMS_AND_CONDITIONS) from requiring
-- a source_accepted_line_uuid while keeping the V1_7 check unchanged for all executable target types.

ALTER TABLE amendment_document_lines
    ALTER COLUMN application_unit_no DROP NOT NULL,
    ADD CONSTRAINT chk_amendment_line_unit_required_unless_none CHECK (
        apply_target_type = 'NONE' OR application_unit_no IS NOT NULL
    ),
    DROP CONSTRAINT chk_amendment_line_source_required,
    ADD CONSTRAINT chk_amendment_line_source_required CHECK (
        apply_target_type = 'NONE'
        OR action_code NOT IN ('UPDATE', 'REMOVE', 'SWAP', 'UPGRADE', 'DOWNGRADE')
        OR source_accepted_line_uuid IS NOT NULL
    );
