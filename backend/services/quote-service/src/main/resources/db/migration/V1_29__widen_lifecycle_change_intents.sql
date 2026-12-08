-- DRG-548: widen quote.lifecycle_changes.intent CHECK constraint from AMEND-only
-- to the canonical 9-intent vocabulary matching CAM AmendmentIntent (V1_7).
-- Create/submit allow-list remains enforced in LifecycleChangeService (AMEND, RENEW).
-- Manual rollback: backend/services/quote-service/src/main/resources/db/rollback/V1_29__revert_lifecycle_change_intents.sql

SET search_path TO quote;

ALTER TABLE lifecycle_changes
    DROP CONSTRAINT IF EXISTS chk_lifecycle_changes_intent,
    ADD CONSTRAINT chk_lifecycle_changes_intent CHECK (intent IN (
        'RENEW', 'AMEND', 'CANCEL', 'SUSPEND', 'RESUME',
        'TRANSFER', 'CONVERT', 'TRUE_UP', 'RESTRUCTURE'
    ));
