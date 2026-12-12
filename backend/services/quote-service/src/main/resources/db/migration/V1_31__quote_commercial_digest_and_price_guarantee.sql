SET search_path TO quote;

-- DRG-996 (A3 + A7): commercial dependency digest for digest-bound staleness/approval invalidation
-- and price_guarantee_end_date (distinct from valid_until quote document expiry).
ALTER TABLE quotes
    ADD COLUMN IF NOT EXISTS commercial_dependency_digest VARCHAR(128),
    ADD COLUMN IF NOT EXISTS price_guarantee_end_date DATE;
