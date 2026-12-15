-- Rollback: db/rollback/R27__drop_rate_tier_rounding_policy_version.sql
-- DRG-1024 / DRG-1022 / DEC-049 / DEC-050:
-- 1. Add rounding_policy_version ('v1' signed REQ-PRC-002 per-tier scale-2 default, 'v2' ISO 4217 minor units)
--    to pricing.rate_tier_schedules.
-- 2. Widen pricing.rate_tiers.flat_fee from NUMERIC(19, 2) to NUMERIC(21, 4) preserving all 17 integer digits
--    plus 4 fractional digits for lossless 3-decimal ISO 4217 currencies (e.g. KWD 12.346).

SET search_path TO pricing;

ALTER TABLE rate_tier_schedules
    ADD COLUMN rounding_policy_version VARCHAR(16) NOT NULL DEFAULT 'v1',
    ADD CONSTRAINT chk_rate_tier_schedules_rounding_policy_version
        CHECK (rounding_policy_version IN ('v1', 'v2'));

ALTER TABLE rate_tiers
    ALTER COLUMN flat_fee TYPE NUMERIC(21, 4);

COMMENT ON COLUMN rate_tier_schedules.rounding_policy_version IS
    'Versioned rounding policy for rate-tier evaluation: v1 (signed REQ-PRC-002 per-tier scale-2 HALF_UP) or v2 (ISO 4217 minor-unit HALF_UP).';
COMMENT ON COLUMN rate_tiers.flat_fee IS
    'Non-negative tier flat fee (NUMERIC(21,4) preserving 17 integer digits and lossless 0..4 minor-unit currency scales).';
