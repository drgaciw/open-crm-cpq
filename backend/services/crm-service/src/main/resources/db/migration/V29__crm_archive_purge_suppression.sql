-- DRG-516 / BC-12-11 / ADR-033: Reversible CRM record archive, retention purge audit, and hashed suppression lists.
-- Additive only: adds nullable archive columns to CRM aggregate tables and creates suppression/purge-audit tables.

ALTER TABLE organizations
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(128);

ALTER TABLE contacts
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(128);

ALTER TABLE leads
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(128);

ALTER TABLE deals
    ADD COLUMN IF NOT EXISTS archived_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS archived_by VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_organizations_archived_at
    ON organizations (archived_at)
    WHERE archived_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_contacts_archived_at
    ON contacts (archived_at)
    WHERE archived_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_leads_archived_at
    ON leads (archived_at)
    WHERE archived_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_deals_archived_at
    ON deals (archived_at)
    WHERE archived_at IS NOT NULL;

CREATE TABLE suppressed_contacts (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    email_sha256 CHAR(64) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    suppressed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    suppressed_by VARCHAR(128) NOT NULL,
    CONSTRAINT uq_suppressed_contacts_tenant_hash UNIQUE (tenant_id, email_sha256),
    CONSTRAINT ck_suppressed_contacts_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_suppressed_contacts_hash CHECK (email_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_suppressed_contacts_reason CHECK (length(btrim(reason)) > 0)
);

CREATE INDEX idx_suppressed_contacts_tenant_at
    ON suppressed_contacts (tenant_id, suppressed_at DESC);

CREATE TABLE suppressed_domains (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    domain_normalized VARCHAR(255) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    suppressed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    suppressed_by VARCHAR(128) NOT NULL,
    CONSTRAINT uq_suppressed_domains_tenant_domain UNIQUE (tenant_id, domain_normalized),
    CONSTRAINT ck_suppressed_domains_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_suppressed_domains_domain CHECK (length(btrim(domain_normalized)) > 0),
    CONSTRAINT ck_suppressed_domains_reason CHECK (length(btrim(reason)) > 0)
);

CREATE INDEX idx_suppressed_domains_tenant_at
    ON suppressed_domains (tenant_id, suppressed_at DESC);

CREATE TABLE crm_purge_audit (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    record_type VARCHAR(32) NOT NULL,
    record_id VARCHAR(64) NOT NULL,
    purge_mode VARCHAR(32) NOT NULL,
    purged_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    purged_by VARCHAR(128) NOT NULL,
    reason VARCHAR(255) NOT NULL,
    CONSTRAINT ck_crm_purge_audit_record_type CHECK (record_type IN ('CONTACT', 'ORGANIZATION', 'DEAL', 'LEAD')),
    CONSTRAINT ck_crm_purge_audit_mode CHECK (purge_mode IN ('RETENTION_DUE', 'ON_DEMAND_ERASURE')),
    CONSTRAINT ck_crm_purge_audit_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_crm_purge_audit_record_id CHECK (length(btrim(record_id)) > 0),
    CONSTRAINT ck_crm_purge_audit_reason CHECK (length(btrim(reason)) > 0)
);

CREATE INDEX idx_crm_purge_audit_tenant_at
    ON crm_purge_audit (tenant_id, purged_at DESC);

COMMENT ON TABLE suppressed_contacts IS
    'DRG-516 / ADR-033 D-04: Tenant-scoped SHA-256 hashes of suppressed contact emails (never plaintext).';
COMMENT ON TABLE suppressed_domains IS
    'DRG-516 / ADR-033 D-04: Tenant-scoped normalized suppressed email domains.';
COMMENT ON TABLE crm_purge_audit IS
    'DRG-516 / ADR-033 D-05: Strictly PII-free audit log recording purge facts without purged record content.';
