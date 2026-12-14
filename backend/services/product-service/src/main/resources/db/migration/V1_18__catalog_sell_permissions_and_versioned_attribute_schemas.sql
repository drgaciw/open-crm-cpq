-- DRG-418 (A1.1..A1.3) & DRG-419 (A2.1..A2.2):
-- Separate product lifecycle state from dated commercial sell permissions, add append-only
-- retirement audit records, and store pinned versioned attribute schema releases.
--
-- Manual rollback script (single transaction, explicit drop order):
--   db/rollback/R1_18__catalog_sell_permissions_and_versioned_attribute_schemas.sql

SET search_path TO product;

CREATE TABLE product_sell_permissions (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    product_id BIGINT NOT NULL,
    successor_product_id BIGINT,
    new_sales_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    new_sales_effective_from DATE,
    new_sales_cutoff_date DATE,
    new_sales_exception_intent VARCHAR(64),
    renewals_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    renewals_cutoff_date DATE,
    co_terms_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    co_terms_cutoff_date DATE,
    expansion_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    expansion_cutoff_date DATE,
    support_allowed BOOLEAN NOT NULL DEFAULT TRUE,
    support_cutoff_date DATE,
    require_incumbent_entitlement BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_sell_permissions_tenant_product
        UNIQUE (tenant_id, product_id),
    CONSTRAINT chk_product_sell_perm_new_sales_dates
        CHECK (new_sales_cutoff_date IS NULL OR new_sales_effective_from IS NULL
               OR new_sales_cutoff_date >= new_sales_effective_from)
);

CREATE INDEX idx_product_sell_permissions_tenant_product
    ON product_sell_permissions (tenant_id, product_id);

CREATE TABLE product_retirement_records (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    product_id BIGINT NOT NULL,
    sku VARCHAR(100) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    effective_date DATE NOT NULL,
    reason VARCHAR(500) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_product_retirement_records_tenant_product
        UNIQUE (tenant_id, product_id),
    CONSTRAINT chk_product_retirement_actor_valid
        CHECK (length(btrim(actor_id)) > 0 AND lower(btrim(actor_id)) <> 'system'),
    CONSTRAINT chk_product_retirement_reason_not_blank
        CHECK (length(btrim(reason)) > 0)
);

CREATE INDEX idx_product_retirement_records_tenant_sku
    ON product_retirement_records (tenant_id, sku);

CREATE OR REPLACE FUNCTION product.reject_product_retirement_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'product.product_retirement_records is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER trg_product_retirement_records_immutable
    BEFORE UPDATE OR DELETE ON product_retirement_records
    FOR EACH ROW
    EXECUTE FUNCTION product.reject_product_retirement_mutation();

CREATE TABLE attribute_schema_releases (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    schema_version INTEGER NOT NULL,
    category_node_id BIGINT,
    status VARCHAR(32) NOT NULL DEFAULT 'PINNED',
    resolved_schema_json TEXT NOT NULL,
    schema_digest VARCHAR(128) NOT NULL,
    pinned_by VARCHAR(128) NOT NULL,
    pinned_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_attribute_schema_releases_tenant_rel_ver
        UNIQUE (tenant_id, release_id, schema_version),
    CONSTRAINT chk_attribute_schema_rel_version
        CHECK (schema_version >= 1),
    CONSTRAINT chk_attribute_schema_rel_status
        CHECK (status IN ('DRAFT', 'PINNED', 'SUPERSEDED'))
);

CREATE INDEX idx_attribute_schema_releases_tenant_rel
    ON attribute_schema_releases (tenant_id, release_id, schema_version DESC);
