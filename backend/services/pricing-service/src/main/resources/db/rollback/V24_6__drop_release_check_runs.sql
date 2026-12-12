-- Rollback: V24_6__create_release_check_runs.sql (DRG-1057)
-- Manual only. Disable release checks and stop submitting runs before applying.
-- Guard: refuse to discard any recorded, superseded or unfinished run.
-- Removes the empty table, its indexes and only the matching pricing history entry.
BEGIN;

SET LOCAL search_path TO pricing;

LOCK TABLE pricing.release_check_runs IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pricing.release_check_runs) THEN
        RAISE EXCEPTION 'release_check_runs is not empty; preserve release evidence before rollback';
    END IF;
END $$;

DROP TABLE pricing.release_check_runs;
DELETE FROM pricing.flyway_schema_history WHERE version = '24.6';

COMMIT;
