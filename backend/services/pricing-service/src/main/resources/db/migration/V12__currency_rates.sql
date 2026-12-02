SET search_path TO pricing;

-- DRG-437: effective-dated, manually entered currency rates. Modeled on V11: btree_gist lets a
-- GiST EXCLUDE constraint mix pair equality with daterange overlap so concurrent writers cannot
-- both insert overlapping windows. Soft-deleted rows are excluded; null effective_to is unbounded;
-- bounds are inclusive, matching the Java overlap rule in CurrencyRateService.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE currency_rates (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    from_currency VARCHAR(3) NOT NULL,
    to_currency VARCHAR(3) NOT NULL,
    rate NUMERIC(19,8) NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT currency_rates_positive_rate CHECK (rate > 0),
    CONSTRAINT currency_rates_distinct_pair CHECK (from_currency <> to_currency),
    CONSTRAINT currency_rates_window_order CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT currency_rates_no_overlapping_range
        EXCLUDE USING gist (
            from_currency WITH =,
            to_currency WITH =,
            daterange(effective_from, effective_to, '[]') WITH &&
        )
        WHERE (is_deleted = false)
);

CREATE INDEX idx_currency_rate_pair_from ON currency_rates (from_currency, to_currency, effective_from);
