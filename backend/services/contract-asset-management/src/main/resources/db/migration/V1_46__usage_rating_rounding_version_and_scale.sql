-- Rollback: db/rollback/R1_46__drop_usage_rating_rounding_version_and_scale.sql
-- DRG-1024 / DRG-1022 / DEC-049 / DEC-050:
-- 1. Add rounding_policy_version ('v1' signed REQ-PRC-002 per-tier scale-2 default, 'v2' ISO 4217 minor units)
--    to rated_usage_periods.
-- 2. Widen rated_usage_periods.rated_amount from numeric(19, 2) to numeric(21, 4) preserving all 17 integer
--    digits plus 4 fractional digits for lossless 3-decimal ISO 4217 currencies (e.g. KWD 12.346).

ALTER TABLE rated_usage_periods
    ADD COLUMN rounding_policy_version varchar(16) NOT NULL DEFAULT 'v1',
    ADD CONSTRAINT chk_rated_usage_rounding_policy_version
        CHECK (rounding_policy_version IN ('v1', 'v2'));

ALTER TABLE rated_usage_periods
    ALTER COLUMN rated_amount TYPE numeric(21, 4);

COMMENT ON COLUMN rated_usage_periods.rounding_policy_version IS
    'Versioned rounding policy pinned during period usage rating: v1 (signed REQ-PRC-002 scale-2 HALF_UP) or v2 (ISO 4217 minor-unit HALF_UP).';
COMMENT ON COLUMN rated_usage_periods.rated_amount IS
    'Non-negative rated period amount (numeric(21,4) preserving 17 integer digits and lossless 0..4 minor-unit currency scales).';
