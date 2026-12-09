-- DRG-498 / BC-16-03: Partner Deal Registration (RegisterDeal & ApproveRegistration with duplicate-account conflict detection).
-- Additive only: creates deal_registrations table and indexes in the active Flyway schema.

CREATE TABLE deal_registrations (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    account_id BIGINT NOT NULL REFERENCES organizations (id),
    partner_id VARCHAR(128) NOT NULL,
    deal_name VARCHAR(255) NOT NULL,
    estimated_amount NUMERIC(19, 4),
    currency_code VARCHAR(3) NOT NULL DEFAULT 'USD',
    status VARCHAR(32) NOT NULL,
    conflict_flagged BOOLEAN NOT NULL DEFAULT FALSE,
    conflicting_registration_ids TEXT,
    registered_by VARCHAR(128) NOT NULL,
    approved_by VARCHAR(128),
    decision_notes TEXT,
    registered_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT ck_deal_registrations_status CHECK (status IN ('SUBMITTED', 'CONFLICT_FLAGGED', 'APPROVED', 'REJECTED')),
    CONSTRAINT ck_deal_registrations_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_deal_registrations_partner CHECK (length(btrim(partner_id)) > 0),
    CONSTRAINT ck_deal_registrations_deal_name CHECK (length(btrim(deal_name)) > 0),
    CONSTRAINT ck_deal_registrations_currency CHECK (currency_code ~ '^[A-Z]{3}$')
);

CREATE INDEX idx_deal_registrations_tenant_account_status
    ON deal_registrations (tenant_id, account_id, status)
    WHERE is_deleted = FALSE;

CREATE INDEX idx_deal_registrations_tenant_status
    ON deal_registrations (tenant_id, status, registered_at DESC)
    WHERE is_deleted = FALSE;

COMMENT ON TABLE deal_registrations IS
    'DRG-498 / BC-16-03: Tenant-scoped partner deal registrations with duplicate-account conflict detection.';
COMMENT ON COLUMN deal_registrations.status IS
    'SUBMITTED, CONFLICT_FLAGGED, APPROVED, or REJECTED.';
COMMENT ON COLUMN deal_registrations.conflicting_registration_ids IS
    'Comma-separated UUIDs of existing active registrations on the same (tenant_id, account_id) when conflict_flagged = TRUE.';
