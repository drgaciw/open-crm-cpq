-- DRG-576 + DRG-599 (DEC-020 / OQ-599-1 Option A Single Home):
-- Effective-dated catalog product relationships, lifecycle eligibility rules, and sales-dispute hold & append-only audit.
--
-- product_relationships                versioned, effective-dated SKU-to-SKU relationships with catalog lifecycle
--                                      (DRAFT/ACTIVE/RETIRED) and sales dispute status (ACTIVE/CONTESTED/RESOLVED).
--                                      Supports 1:N target SKUs per (tenant, source_sku, relationship_type) and
--                                      immutable versions via unique index.
-- product_eligibility                  effective-dated lifecycle-action eligibility rules per SKU.
-- product_relationship_dispute_audit   append-only audit log for dispute opens, resolutions, and refused non-Admin
--                                      resolution attempts; enforced at DB level via BEFORE UPDATE OR DELETE trigger
--                                      raising SQLSTATE 42501.
--
-- Manual rollback script (non-cascading): db/rollback/V1_16__revert_product_relationships_and_disputes.sql

SET search_path TO product;

CREATE TABLE product_relationships (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128),
    source_sku VARCHAR(128) NOT NULL,
    target_sku VARCHAR(128) NOT NULL,
    relationship_type VARCHAR(32) NOT NULL,
    relationship_version INTEGER NOT NULL,
    lifecycle_status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    dispute_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    effective_from DATE NOT NULL,
    effective_to DATE,
    catalog_version VARCHAR(64),
    quantity_mapping TEXT,
    dispute_reason TEXT,
    resolution_note TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_product_relationships_version CHECK (relationship_version >= 1),
    CONSTRAINT chk_product_relationships_type CHECK (relationship_type IN (
        'UPGRADE', 'DOWNGRADE', 'SWAP', 'SUCCESSOR', 'ADD_ON_OF', 'MAINTENANCE_FOR', 'COMPOSITION'
    )),
    CONSTRAINT chk_product_relationships_lifecycle_status CHECK (lifecycle_status IN (
        'DRAFT', 'ACTIVE', 'RETIRED'
    )),
    CONSTRAINT chk_product_relationships_dispute_status CHECK (dispute_status IN (
        'ACTIVE', 'CONTESTED', 'RESOLVED'
    )),
    CONSTRAINT chk_product_relationships_effective_dates CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT chk_product_relationships_no_self_link CHECK (source_sku <> target_sku)
);

CREATE UNIQUE INDEX uq_product_relationships_version
    ON product_relationships (COALESCE(tenant_id, ''), source_sku, target_sku, relationship_type, relationship_version);

CREATE INDEX idx_product_relationships_lookup
    ON product_relationships (COALESCE(tenant_id, ''), source_sku, relationship_type, lifecycle_status);

CREATE TABLE product_eligibility (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128),
    sku VARCHAR(128) NOT NULL,
    lifecycle_action VARCHAR(32) NOT NULL,
    eligible BOOLEAN NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    refusal_reason VARCHAR(64),
    catalog_version VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_product_eligibility_lifecycle_action CHECK (lifecycle_action IN (
        'RENEW', 'AMEND', 'UPGRADE', 'DOWNGRADE', 'SWAP', 'CANCEL', 'CONVERT'
    )),
    CONSTRAINT chk_product_eligibility_effective_dates CHECK (effective_to IS NULL OR effective_to >= effective_from)
);

CREATE INDEX idx_product_eligibility_lookup
    ON product_eligibility (COALESCE(tenant_id, ''), sku, lifecycle_action, effective_from);

CREATE TABLE product_relationship_dispute_audit (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128),
    relationship_id BIGINT NOT NULL REFERENCES product_relationships (id),
    relationship_version INTEGER NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    actor_roles VARCHAR(255),
    from_status VARCHAR(16),
    to_status VARCHAR(16),
    reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_product_rel_dispute_audit_version CHECK (relationship_version >= 1),
    CONSTRAINT chk_product_rel_dispute_audit_event_type CHECK (event_type IN (
        'DISPUTE_OPENED', 'DISPUTE_RESOLVED', 'RESOLVE_REFUSED'
    ))
);

CREATE INDEX idx_product_rel_dispute_audit_rel
    ON product_relationship_dispute_audit (relationship_id, created_at);

CREATE FUNCTION product_rel_dispute_audit_reject_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed (DRG-599)', TG_TABLE_NAME, TG_OP
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_product_rel_dispute_audit_immutable
    BEFORE UPDATE OR DELETE ON product_relationship_dispute_audit
    FOR EACH ROW EXECUTE FUNCTION product_rel_dispute_audit_reject_change();

COMMENT ON TABLE product_relationships IS
    'DRG-576 + DRG-599 single-home effective-dated product relationships with immutable versions and sales dispute status.';
COMMENT ON TABLE product_eligibility IS
    'DRG-576 effective-dated lifecycle-action eligibility rules per SKU.';
COMMENT ON TABLE product_relationship_dispute_audit IS
    'DRG-599 append-only audit log for relationship dispute open, resolve, and refused non-Admin resolve attempts.';
