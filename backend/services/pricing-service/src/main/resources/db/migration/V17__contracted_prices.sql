SET search_path TO pricing;

-- DRG-436 (BC-03-06) contracted prices: the negotiated unit price of one SKU for one account
-- in one currency over a validity window. Append-only from the application: rows are recorded,
-- never amended.
--
-- Semantics:
--   * validity window is inclusive [valid_from, valid_to]; valid_to NULL = open-ended
--     (same inclusive convention as V11 and V14).
--   * at most one live row per customer + product + currency on any date.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE contracted_prices (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    customer_external_id VARCHAR(255) NOT NULL,
    product_external_id VARCHAR(255) NOT NULL,
    currency_code VARCHAR(3) NOT NULL,
    unit_price NUMERIC(19,6) NOT NULL,
    valid_from DATE NOT NULL,
    valid_to DATE,
    agreement_reference VARCHAR(255),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT contracted_prices_unit_price_non_negative
        CHECK (unit_price >= 0),
    CONSTRAINT contracted_prices_currency_format
        CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT contracted_prices_validity_window
        CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT contracted_prices_no_overlap
        EXCLUDE USING gist (
            customer_external_id WITH =,
            product_external_id WITH =,
            currency_code WITH =,
            daterange(valid_from, valid_to, '[]') WITH &&
        )
        WHERE (is_deleted = false)
);

CREATE INDEX idx_contracted_price_lookup
    ON contracted_prices (customer_external_id, product_external_id, currency_code, valid_from)
    WHERE is_deleted = false;
