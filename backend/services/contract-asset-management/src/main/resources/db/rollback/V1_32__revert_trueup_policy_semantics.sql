-- Manual rollback of V1_32 (DRG-569 / DEC-016 Decision 4).
-- Drops V1_32 constraints and additive columns, restores V1_31 aggregation and backdating
-- check constraints in a single transaction (no cascading drops), and deletes version 1.32
-- from flyway_schema_history for clean re-migration.
BEGIN;

ALTER TABLE capacity_trueup_assessments
    DROP CONSTRAINT IF EXISTS chk_trueup_extended_amounts_non_negative,
    DROP CONSTRAINT IF EXISTS chk_trueup_overage_multiplier,
    DROP CONSTRAINT IF EXISTS chk_trueup_overage_rate_mode,
    DROP CONSTRAINT IF EXISTS chk_trueup_aggregation,
    DROP CONSTRAINT IF EXISTS chk_trueup_backdating,
    DROP COLUMN IF EXISTS carry_forward_shortfall,
    DROP COLUMN IF EXISTS backdating_amount,
    DROP COLUMN IF EXISTS excess_core_months,
    DROP COLUMN IF EXISTS licence_amount,
    DROP COLUMN IF EXISTS overage_multiplier,
    DROP COLUMN IF EXISTS overage_rate_mode,
    ADD CONSTRAINT chk_trueup_aggregation
        CHECK (aggregation IN ('PEAK', 'AVERAGE', 'SUM')),
    ADD CONSTRAINT chk_trueup_backdating
        CHECK (backdating_rule IN ('NONE', 'EFFECTIVE_DATE', 'PERIOD_START'));

DELETE FROM flyway_schema_history WHERE version = '1.32';

COMMIT;
