SET search_path TO pricing;

-- DRG-337 (BC-03-12) usage-tier rating schedules for quoting:
-- Tenant-scoped usage rate-tier schedules (GRADUATED, VOLUME, STAIRSTEP) over inclusive validity
-- windows [valid_from, valid_to] (valid_to NULL = open-ended), matching V17 btree_gist semantics.
-- Explicitly separated from ADR-023 D-07/D-09 ramp pricing and BC-03-05 adjustment rules.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE rate_tier_schedules (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    product_external_id VARCHAR(255) NOT NULL,
    metric_code VARCHAR(100) NOT NULL,
    currency_code VARCHAR(3) NOT NULL,
    tier_model VARCHAR(20) NOT NULL,
    unit_of_measure VARCHAR(64),
    valid_from DATE NOT NULL,
    valid_to DATE,
    schedule_version INTEGER NOT NULL DEFAULT 1,
    description VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT rate_tier_schedules_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT rate_tier_schedules_product_not_blank
        CHECK (length(btrim(product_external_id)) > 0),
    CONSTRAINT rate_tier_schedules_metric_not_blank
        CHECK (length(btrim(metric_code)) > 0),
    CONSTRAINT rate_tier_schedules_currency_format
        CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT rate_tier_schedules_tier_model_check
        CHECK (tier_model IN ('GRADUATED', 'VOLUME', 'STAIRSTEP')),
    CONSTRAINT rate_tier_schedules_validity_window
        CHECK (valid_to IS NULL OR valid_to >= valid_from),
    CONSTRAINT rate_tier_schedules_version_positive
        CHECK (schedule_version >= 1),
    CONSTRAINT rate_tier_schedules_no_overlap
        EXCLUDE USING gist (
            tenant_id WITH =,
            product_external_id WITH =,
            metric_code WITH =,
            currency_code WITH =,
            daterange(valid_from, valid_to, '[]') WITH &&
        )
        WHERE (is_deleted = false)
);

CREATE INDEX idx_rate_tier_schedules_lookup
    ON rate_tier_schedules (tenant_id, product_external_id, metric_code, currency_code, valid_from)
    WHERE is_deleted = false;

CREATE INDEX idx_rate_tier_schedules_tenant_uuid
    ON rate_tier_schedules (tenant_id, uuid)
    WHERE is_deleted = false;

CREATE TABLE rate_tiers (
    id BIGSERIAL PRIMARY KEY,
    schedule_id BIGINT NOT NULL REFERENCES rate_tier_schedules (id),
    tier_order INTEGER NOT NULL,
    lower_bound NUMERIC(19,4) NOT NULL,
    upper_bound NUMERIC(19,4),
    unit_rate NUMERIC(19,4) NOT NULL,
    flat_fee NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    CONSTRAINT rate_tiers_order_positive
        CHECK (tier_order >= 1),
    CONSTRAINT rate_tiers_lower_bound_non_negative
        CHECK (lower_bound >= 0),
    CONSTRAINT rate_tiers_bounds_valid
        CHECK (upper_bound IS NULL OR upper_bound > lower_bound),
    CONSTRAINT rate_tiers_unit_rate_non_negative
        CHECK (unit_rate >= 0),
    CONSTRAINT rate_tiers_flat_fee_non_negative
        CHECK (flat_fee >= 0),
    CONSTRAINT uq_rate_tiers_schedule_order
        UNIQUE (schedule_id, tier_order)
);

CREATE INDEX idx_rate_tiers_schedule_id
    ON rate_tiers (schedule_id, tier_order);
