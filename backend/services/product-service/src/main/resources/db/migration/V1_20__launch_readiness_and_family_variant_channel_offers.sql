-- DRG-1064 (N2.1..N2.2, A8.1/A8.3) & DRG-1065 (N3.1..N3.2):
-- Append-only channel/market launch readiness evidence & verdict ledgers (42501-protected)
-- and 3-layer Product Family -> Sellable Variant -> Dated Channel Offer tables.
--
-- Manual rollback script (single transaction, explicit reverse drop order, strictly outside db/migration):
--   db/rollback/R1_20__launch_readiness_and_family_variant_channel_offers.sql

SET search_path TO product;

CREATE TABLE launch_readiness_check_evidence (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    release_digest VARCHAR(128) NOT NULL,
    target_sku VARCHAR(100) NOT NULL,
    market VARCHAR(64) NOT NULL,
    channel VARCHAR(64) NOT NULL,
    locale VARCHAR(32) NOT NULL,
    check_category VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    owner_id VARCHAR(128) NOT NULL,
    evidence_link VARCHAR(512),
    justification TEXT,
    recorded_by VARCHAR(128) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_launch_readiness_check_status
        CHECK (status IN ('PASS', 'FAIL', 'MISSING', 'STALE', 'JUSTIFIED_NOT_APPLICABLE'))
);

CREATE INDEX idx_launch_readiness_evidence_scope
    ON launch_readiness_check_evidence (tenant_id, release_id, release_digest, market, channel, locale);

CREATE OR REPLACE FUNCTION product.reject_launch_readiness_evidence_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'product.launch_readiness_check_evidence is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER trg_launch_readiness_check_evidence_immutable
    BEFORE UPDATE OR DELETE ON launch_readiness_check_evidence
    FOR EACH ROW
    EXECUTE FUNCTION product.reject_launch_readiness_evidence_mutation();

CREATE TABLE launch_readiness_verdicts (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    release_digest VARCHAR(128) NOT NULL,
    scope_key VARCHAR(256) NOT NULL,
    market VARCHAR(64) NOT NULL,
    channel VARCHAR(64) NOT NULL,
    locale VARCHAR(32) NOT NULL,
    proposer_id VARCHAR(128) NOT NULL,
    reviewer_id VARCHAR(128) NOT NULL,
    verdict_status VARCHAR(32) NOT NULL,
    completeness_percent NUMERIC(5,2) NOT NULL,
    proposal_score INTEGER NOT NULL,
    verdict_signature VARCHAR(128) NOT NULL,
    invalidated_by_digest VARCHAR(128),
    detail TEXT,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_launch_readiness_verdict_status
        CHECK (verdict_status IN ('APPROVED', 'REJECTED', 'INVALIDATED')),
    CONSTRAINT chk_launch_readiness_independent_approval
        CHECK (verdict_status <> 'APPROVED' OR lower(btrim(proposer_id)) <> lower(btrim(reviewer_id)))
);

CREATE INDEX idx_launch_readiness_verdicts_scope
    ON launch_readiness_verdicts (tenant_id, release_id, release_digest, scope_key);

CREATE OR REPLACE FUNCTION product.reject_launch_readiness_verdict_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'product.launch_readiness_verdicts is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER trg_launch_readiness_verdicts_immutable
    BEFORE UPDATE OR DELETE ON launch_readiness_verdicts
    FOR EACH ROW
    EXECUTE FUNCTION product.reject_launch_readiness_verdict_mutation();

CREATE TABLE product_families (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    family_code VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    common_specs_json TEXT NOT NULL,
    declared_axes_json TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_families_tenant_code
        UNIQUE (tenant_id, family_code)
);

CREATE INDEX idx_product_families_tenant
    ON product_families (tenant_id, family_code);

CREATE TABLE product_sellable_variants (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    family_id BIGINT NOT NULL REFERENCES product_families (id),
    sku VARCHAR(100) NOT NULL,
    fulfillment_identity VARCHAR(128) NOT NULL,
    order_identifier VARCHAR(128) NOT NULL,
    axis_values_json TEXT NOT NULL,
    axis_signature VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_sellable_variants_tenant_sku
        UNIQUE (tenant_id, sku),
    CONSTRAINT uq_product_sellable_variants_family_axes
        UNIQUE (tenant_id, family_id, axis_signature)
);

CREATE INDEX idx_product_sellable_variants_family
    ON product_sellable_variants (tenant_id, family_id);

CREATE TABLE product_channel_offers (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    variant_id BIGINT NOT NULL REFERENCES product_sellable_variants (id),
    offer_code VARCHAR(128) NOT NULL,
    offer_version INTEGER NOT NULL DEFAULT 1,
    channel VARCHAR(64) NOT NULL,
    market VARCHAR(64) NOT NULL,
    term_code VARCHAR(64) NOT NULL,
    assortment VARCHAR(128),
    localized_content_json TEXT,
    price_book_ref VARCHAR(128) NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    requires_partner_auth BOOLEAN NOT NULL DEFAULT FALSE,
    authorized_partner_accounts_json TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_channel_offers_variant_code_ver
        UNIQUE (tenant_id, variant_id, offer_code, offer_version),
    CONSTRAINT chk_product_channel_offers_dates
        CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT chk_product_channel_offers_status
        CHECK (status IN ('ACTIVE', 'WITHDRAWN'))
);

CREATE INDEX idx_product_channel_offers_search
    ON product_channel_offers (tenant_id, channel, market, status);
