-- DRG-422 (BC-01-05, Dec 11 Approved A1.1..A1.2):
-- Tenant-scoped catalog eligibility rules keyed by (product, account, segment, region, selling_channel, intent, release_version).
-- Fail-closed evaluation: absent, expired, or unconfigured scope rules never confer eligibility.
--
-- Manual rollback script (single transaction, no cascading drops):
--   db/rollback/V1_17__drop_scoped_eligibility_rules.sql

SET search_path TO product;

CREATE TABLE scoped_eligibility_rules (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    product_id BIGINT NOT NULL,
    account_id VARCHAR(128),
    segment VARCHAR(64),
    region VARCHAR(64),
    selling_channel VARCHAR(64),
    intent VARCHAR(32),
    release_version VARCHAR(64),
    verdict VARCHAR(16) NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    reason_code VARCHAR(64) NOT NULL,
    policy_version INTEGER NOT NULL DEFAULT 1,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_scoped_eligibility_verdict CHECK (verdict IN (
        'ELIGIBLE', 'INELIGIBLE', 'UNDETERMINED'
    )),
    CONSTRAINT chk_scoped_eligibility_policy_version CHECK (policy_version >= 1),
    CONSTRAINT chk_scoped_eligibility_effective_dates CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX idx_scoped_eligibility_rules_lookup
    ON scoped_eligibility_rules (tenant_id, product_id, active);

COMMENT ON TABLE scoped_eligibility_rules IS
    'DRG-422 (A1.1..A1.2) tenant-scoped fail-closed catalog eligibility rules per offer, account, channel, segment, region, intent, and release.';
