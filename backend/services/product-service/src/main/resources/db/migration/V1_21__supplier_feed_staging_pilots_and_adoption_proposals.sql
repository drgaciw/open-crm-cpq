-- DRG-1066 (N4.1..N4.2), DRG-1067 (N5.1..N5.2), DRG-1068 (N6.1..N6.2):
-- Supplier feed staging & idempotent atomic draft apply, product proposal consolidation & controlled pilots,
-- and deduplicated adoption / retirement human-review proposals.
--
-- Manual rollback script (single transaction, explicit reverse drop order, strictly outside db/migration):
--   db/rollback/R1_21__supplier_feed_staging_pilots_and_adoption_proposals.sql

SET search_path TO product;

CREATE TABLE supplier_feed_batches (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    source VARCHAR(128) NOT NULL,
    external_id VARCHAR(128) NOT NULL,
    revision VARCHAR(64) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    status VARCHAR(32) NOT NULL,
    draft_id VARCHAR(64),
    total_rows INTEGER NOT NULL,
    valid_rows INTEGER NOT NULL,
    error_rows INTEGER NOT NULL,
    applied_change_count INTEGER NOT NULL DEFAULT 0,
    summary_json TEXT NOT NULL,
    applied_by VARCHAR(128),
    applied_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_supplier_feed_batches_idempotency
        UNIQUE (tenant_id, source, idempotency_key),
    CONSTRAINT chk_supplier_feed_batches_status
        CHECK (status IN ('PREVIEWED', 'APPLIED_DRAFT', 'REJECTED'))
);

CREATE INDEX idx_supplier_feed_batches_tenant_source
    ON supplier_feed_batches (tenant_id, source, external_id);

CREATE TABLE supplier_feed_staged_draft_items (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    batch_id BIGINT NOT NULL REFERENCES supplier_feed_batches (id),
    draft_id VARCHAR(64) NOT NULL,
    row_number INTEGER NOT NULL,
    sku VARCHAR(100) NOT NULL,
    operation VARCHAR(32) NOT NULL,
    normalized_unit VARCHAR(32) NOT NULL,
    base_revision VARCHAR(64),
    payload_json TEXT NOT NULL,
    source_lineage VARCHAR(256) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_supplier_feed_draft_item_op
        CHECK (operation IN ('INSERT', 'REVISE', 'RETIRE'))
);

CREATE INDEX idx_supplier_feed_draft_items_batch
    ON supplier_feed_staged_draft_items (tenant_id, batch_id, row_number);

CREATE TABLE product_proposals (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    capability_key VARCHAR(128) NOT NULL,
    linked_sku VARCHAR(100),
    customer_problem TEXT NOT NULL,
    owner_id VARCHAR(128),
    target_segment VARCHAR(128),
    proposed_commercial_model VARCHAR(128),
    success_metric VARCHAR(256),
    baseline VARCHAR(256),
    review_date DATE,
    stop_condition VARCHAR(512),
    decision VARCHAR(32) NOT NULL DEFAULT 'INTAKE',
    source_references_json TEXT NOT NULL,
    pilot_scope_json TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_proposals_tenant_capability
        UNIQUE (tenant_id, capability_key),
    CONSTRAINT chk_product_proposals_decision
        CHECK (decision IN ('INTAKE', 'DECLINE', 'REVISE', 'PILOT', 'SCALE'))
);

CREATE INDEX idx_product_proposals_tenant
    ON product_proposals (tenant_id, decision);

CREATE TABLE product_pilot_enrollments (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    proposal_id BIGINT NOT NULL REFERENCES product_proposals (id),
    account_id VARCHAR(128) NOT NULL,
    eligible BOOLEAN NOT NULL,
    pilot_start_date DATE NOT NULL,
    pilot_end_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_pilot_enrollments_account
        UNIQUE (tenant_id, proposal_id, account_id),
    CONSTRAINT chk_product_pilot_enrollments_dates
        CHECK (pilot_end_date >= pilot_start_date),
    CONSTRAINT chk_product_pilot_enrollments_status
        CHECK (status IN ('ENROLLED', 'REJECTED', 'EXPIRED'))
);

CREATE INDEX idx_product_pilot_enrollments_proposal
    ON product_pilot_enrollments (tenant_id, proposal_id);

CREATE TABLE product_adoption_review_proposals (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    release_id VARCHAR(64) NOT NULL,
    offer_sku VARCHAR(100) NOT NULL,
    proposal_action VARCHAR(32) NOT NULL,
    dedup_key VARCHAR(256) NOT NULL,
    summary_json TEXT NOT NULL,
    renewal_contract_count INTEGER NOT NULL DEFAULT 0,
    contested_hold_count INTEGER NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_product_adoption_proposals_dedup
        UNIQUE (tenant_id, dedup_key),
    CONSTRAINT chk_product_adoption_proposals_action
        CHECK (proposal_action IN ('FIX', 'PROMOTE', 'MIGRATE', 'SUNSET')),
    CONSTRAINT chk_product_adoption_proposals_status
        CHECK (status IN ('OPEN', 'REVIEWED', 'CLOSED'))
);

CREATE INDEX idx_product_adoption_proposals_tenant
    ON product_adoption_review_proposals (tenant_id, offer_sku, status);
