-- Manual non-destructive rollback for V1_46__usage_rating_rounding_version_and_scale.sql (DEC-049 / DEC-050).
-- Strictly outside db/migration/; single transaction; zero destructive drops; fails closed if any non-v1
-- period or fractional rated_amount beyond scale 2 exists to prevent silent truncation of v2 values (e.g. KWD 12.346).

BEGIN;

-- Acquire ACCESS EXCLUSIVE lock before the lossy-rollback guard to block concurrent writes.
LOCK TABLE rated_usage_periods IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM rated_usage_periods
        WHERE rounding_policy_version <> 'v1'
    ) THEN
        RAISE EXCEPTION 'Refusing rollback of V1_46: non-v1 rounding_policy_version rows exist in rated_usage_periods';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM rated_usage_periods
        WHERE rated_amount <> ROUND(rated_amount, 2)
    ) THEN
        RAISE EXCEPTION 'Refusing rollback of V1_46: fractional precision beyond scale 2 exists in rated_usage_periods.rated_amount';
    END IF;
END
$$;

ALTER TABLE rated_usage_periods
    ALTER COLUMN rated_amount TYPE numeric(19, 2);

ALTER TABLE rated_usage_periods
    DROP CONSTRAINT IF EXISTS chk_rated_usage_rounding_policy_version;

ALTER TABLE rated_usage_periods
    DROP COLUMN IF EXISTS rounding_policy_version;

DELETE FROM flyway_schema_history WHERE version = '1.46';

COMMIT;
