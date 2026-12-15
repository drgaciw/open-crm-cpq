-- Manual non-destructive rollback for V27__rate_tier_rounding_policy_version.sql (DEC-049 / DEC-050).
-- Strictly outside db/migration/; single transaction; zero destructive drops; fails closed if any non-v1
-- schedule or fractional flat_fee beyond scale 2 exists to prevent silent truncation of v2 values (e.g. KWD 12.346).

BEGIN;

SET LOCAL search_path TO pricing;

-- Acquire ACCESS EXCLUSIVE locks in V27 table order before the lossy-rollback guard to block concurrent writes.
LOCK TABLE rate_tier_schedules, rate_tiers IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM rate_tier_schedules
        WHERE rounding_policy_version <> 'v1'
    ) THEN
        RAISE EXCEPTION 'Refusing rollback of V27: non-v1 rounding_policy_version rows exist in pricing.rate_tier_schedules';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM rate_tiers
        WHERE flat_fee <> ROUND(flat_fee, 2)
    ) THEN
        RAISE EXCEPTION 'Refusing rollback of V27: fractional precision beyond scale 2 exists in pricing.rate_tiers.flat_fee';
    END IF;
END
$$;

ALTER TABLE rate_tiers
    ALTER COLUMN flat_fee TYPE NUMERIC(19, 2);

ALTER TABLE rate_tier_schedules
    DROP CONSTRAINT IF EXISTS chk_rate_tier_schedules_rounding_policy_version;

ALTER TABLE rate_tier_schedules
    DROP COLUMN IF EXISTS rounding_policy_version;

DELETE FROM pricing.flyway_schema_history WHERE version = '27';

COMMIT;
