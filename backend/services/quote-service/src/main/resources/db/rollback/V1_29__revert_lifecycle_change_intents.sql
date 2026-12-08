-- Manual rollback for V1_29__widen_lifecycle_change_intents.sql (DRG-548).
-- Safe only when no rows with intent <> 'AMEND' exist in quote.lifecycle_changes.

BEGIN;

SET LOCAL search_path TO quote;

ALTER TABLE lifecycle_changes
    DROP CONSTRAINT IF EXISTS chk_lifecycle_changes_intent,
    ADD CONSTRAINT chk_lifecycle_changes_intent CHECK (intent = 'AMEND');

DELETE FROM flyway_schema_history WHERE version = '1.29';

COMMIT;
