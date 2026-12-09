-- Manual rollback for V1_41__enforce_single_usage_supersession.sql (single transaction, no implicit dependent drops).
BEGIN;

DROP INDEX IF EXISTS uq_usage_records_single_supersession;
DELETE FROM flyway_schema_history WHERE version = '1.41';

COMMIT;
