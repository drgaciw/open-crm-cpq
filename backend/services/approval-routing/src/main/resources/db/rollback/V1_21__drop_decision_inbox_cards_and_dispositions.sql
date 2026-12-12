-- Manual guarded rollback for V1_21__decision_inbox_cards_and_dispositions.sql (DRG-1074).
-- Single-transaction, explicit-drop rollback in reverse FK order without cascading drops.

BEGIN;

DROP INDEX IF EXISTS idx_decision_dismissal_telemetry_eval;
DROP TABLE IF EXISTS decision_dismissal_quality_telemetry;

DROP INDEX IF EXISTS uq_decision_inbox_dispositions_card_rev_once;
DROP INDEX IF EXISTS uq_decision_inbox_dispositions_card_idem;
DROP TABLE IF EXISTS decision_inbox_dispositions;

DROP INDEX IF EXISTS idx_decision_inbox_cards_tenant_status;
DROP INDEX IF EXISTS uq_decision_inbox_cards_subject_revision;
DROP TABLE IF EXISTS decision_inbox_cards;

DELETE FROM flyway_schema_history WHERE version = '1.21';

COMMIT;
