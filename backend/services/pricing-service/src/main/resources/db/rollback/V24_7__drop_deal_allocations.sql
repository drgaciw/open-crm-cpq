-- Rollback: V24_7__create_deal_allocations.sql (DRG-1059)
-- Manual only. Disable allocation and stop accepting or reversing concessions before applying.
-- Guard: refuse to discard any accepted or reversed allocation.
-- Removes the empty table, its indexes and only the matching pricing history entry.
BEGIN;

SET LOCAL search_path TO pricing;

LOCK TABLE pricing.deal_allocations IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pricing.deal_allocations) THEN
        RAISE EXCEPTION 'deal_allocations is not empty; preserve allocation evidence before rollback';
    END IF;
END $$;

DROP TABLE pricing.deal_allocations;
DELETE FROM pricing.flyway_schema_history WHERE version = '24.7';

COMMIT;
