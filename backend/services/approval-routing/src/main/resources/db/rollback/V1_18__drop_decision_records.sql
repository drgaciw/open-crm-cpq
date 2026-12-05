-- Guarded rollback for V1_18. Not a Flyway migration.
-- Drops the DRG-310 decision ledger. Run only before any DecisionRecorded consumer depends on the rows.

DROP TABLE IF EXISTS decision_records;
DROP FUNCTION IF EXISTS reject_decision_records_mutation();

DELETE FROM flyway_schema_history WHERE version = '1.18';
