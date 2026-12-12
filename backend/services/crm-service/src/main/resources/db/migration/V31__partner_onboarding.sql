-- DRG-496 / BC-16-01: Partner Onboarding & Partner Quoting Access.
-- Additive only: creates partner_accounts and partner_account_scopes in the active Flyway schema.

CREATE TABLE partner_accounts (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    organization_id BIGINT NOT NULL REFERENCES organizations (id),
    partner_name VARCHAR(255) NOT NULL,
    tier VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    assigned_pricebook_id VARCHAR(128),
    partner_role VARCHAR(64) NOT NULL DEFAULT 'PARTNER_QUOTER',
    onboarded_by VARCHAR(128) NOT NULL,
    onboarded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_partner_accounts_tenant_org UNIQUE (tenant_id, organization_id),
    CONSTRAINT ck_partner_accounts_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_partner_accounts_name CHECK (length(btrim(partner_name)) > 0),
    CONSTRAINT ck_partner_accounts_tier CHECK (length(btrim(tier)) > 0),
    CONSTRAINT ck_partner_accounts_status CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED', 'OFFBOARDED')),
    CONSTRAINT ck_partner_accounts_role CHECK (length(btrim(partner_role)) > 0),
    CONSTRAINT ck_partner_accounts_onboarded_by CHECK (length(btrim(onboarded_by)) > 0)
);

CREATE INDEX idx_partner_accounts_tenant_status
    ON partner_accounts (tenant_id, status, onboarded_at DESC);

CREATE TABLE partner_account_scopes (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    partner_account_id UUID NOT NULL REFERENCES partner_accounts (id),
    customer_organization_id BIGINT NOT NULL REFERENCES organizations (id),
    price_list_id VARCHAR(128),
    assigned_by VARCHAR(128) NOT NULL,
    assigned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_partner_account_scopes_partner_customer
        UNIQUE (tenant_id, partner_account_id, customer_organization_id),
    CONSTRAINT ck_partner_account_scopes_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_partner_account_scopes_assigned_by CHECK (length(btrim(assigned_by)) > 0)
);

CREATE INDEX idx_partner_account_scopes_tenant_partner
    ON partner_account_scopes (tenant_id, partner_account_id);

CREATE INDEX idx_partner_account_scopes_tenant_customer
    ON partner_account_scopes (tenant_id, customer_organization_id);

COMMENT ON TABLE partner_accounts IS
    'DRG-496 / BC-16-01: Tenant-scoped channel partner accounts with tier, assigned pricebook, partner role, and lifecycle status.';
COMMENT ON TABLE partner_account_scopes IS
    'DRG-496 / BC-16-01: Explicit customer organization and price-list visibility grants for partner quoting access.';
