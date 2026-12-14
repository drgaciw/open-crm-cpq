-- DRG-420 (A3.1..A3.3) & DRG-1063 (N1.1..N1.2, A8.1..A8.3):
-- Immutable frozen multi-level bundle snapshots, historical structure repair cases,
-- product change-impact previews, and release-readiness discrepancy records.
--
-- Manual rollback script (single transaction, explicit drop order, strictly outside db/migration):
--   db/rollback/R1_19__frozen_bundle_snapshots_and_change_impact_preview.sql

SET search_path TO product;

CREATE TABLE frozen_bundle_snapshots (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_version VARCHAR(64) NOT NULL,
    root_bundle_id BIGINT NOT NULL,
    root_product_id BIGINT NOT NULL,
    root_sku VARCHAR(100) NOT NULL,
    max_depth INTEGER NOT NULL,
    total_node_count INTEGER NOT NULL,
    structure_json TEXT NOT NULL,
    structure_digest VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'FROZEN',
    frozen_by VARCHAR(128) NOT NULL,
    frozen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_frozen_bundle_snapshots_tenant_rel_prod
        UNIQUE (tenant_id, release_version, root_product_id),
    CONSTRAINT chk_frozen_bundle_snapshots_depth
        CHECK (max_depth >= 1 AND max_depth <= 3),
    CONSTRAINT chk_frozen_bundle_snapshots_nodes
        CHECK (total_node_count >= 0 AND total_node_count <= 1000),
    CONSTRAINT chk_frozen_bundle_snapshots_status
        CHECK (status IN ('FROZEN', 'REPAIR_REQUIRED'))
);

CREATE INDEX idx_frozen_bundle_snapshots_tenant_rel
    ON frozen_bundle_snapshots (tenant_id, release_version, root_product_id);

CREATE OR REPLACE FUNCTION product.reject_frozen_bundle_snapshot_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' OR OLD.status = 'FROZEN' THEN
        RAISE EXCEPTION 'product.frozen_bundle_snapshots is immutable once FROZEN; % is prohibited', TG_OP
            USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_frozen_bundle_snapshots_immutable
    BEFORE UPDATE OR DELETE ON frozen_bundle_snapshots
    FOR EACH ROW
    EXECUTE FUNCTION product.reject_frozen_bundle_snapshot_mutation();

CREATE TABLE bundle_structure_repair_cases (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_version VARCHAR(64) NOT NULL,
    root_product_id BIGINT NOT NULL,
    missing_component_sku VARCHAR(100) NOT NULL,
    missing_revision VARCHAR(64) NOT NULL,
    order_reference VARCHAR(128),
    error_code VARCHAR(64) NOT NULL DEFAULT 'MISSING_HISTORICAL_STRUCTURE',
    detail TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_bundle_repair_status
        CHECK (status IN ('OPEN', 'RESOLVED'))
);

CREATE INDEX idx_bundle_repair_cases_tenant_rel
    ON bundle_structure_repair_cases (tenant_id, release_version, root_product_id);

CREATE TABLE product_change_impact_previews (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    target_sku VARCHAR(100) NOT NULL,
    active_release VARCHAR(64) NOT NULL,
    candidate_release VARCHAR(64) NOT NULL,
    change_kind VARCHAR(64) NOT NULL,
    coverage_complete BOOLEAN NOT NULL,
    retirement_blocked BOOLEAN NOT NULL,
    preview_json TEXT NOT NULL,
    preview_digest VARCHAR(128) NOT NULL,
    evaluated_by VARCHAR(128) NOT NULL,
    evaluated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX idx_product_change_impact_tenant_sku
    ON product_change_impact_previews (tenant_id, target_sku, evaluated_at DESC);

CREATE TABLE release_readiness_discrepancies (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    market_scope VARCHAR(64) NOT NULL,
    source_reference VARCHAR(256) NOT NULL,
    product_owner VARCHAR(128) NOT NULL,
    discrepancy_code VARCHAR(64) NOT NULL,
    detail TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_release_discrepancy_status
        CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED'))
);

CREATE INDEX idx_release_discrepancies_tenant_rel
    ON release_readiness_discrepancies (tenant_id, release_id, market_scope);
