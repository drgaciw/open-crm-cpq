SET search_path TO quote;

-- DRG-421 (Catalog A4: Immutable commercial release promotion/rollback & quote revision binding),
-- DRG-576 (Catalog A7.1: Continuation line relationship decision persistence),
-- DRG-599 (Catalog A7.2: Whole-amendment MAPPING_CONTESTED hold & immutable dispute history).

CREATE TABLE commercial_releases (
    id                      UUID            PRIMARY KEY,
    tenant_id               VARCHAR(64)     NOT NULL,
    environment             VARCHAR(32)     NOT NULL,
    release_key             VARCHAR(64)     NOT NULL,
    catalog_version         VARCHAR(64)     NOT NULL,
    bundle_version          VARCHAR(64)     NOT NULL,
    schema_version          VARCHAR(64)     NOT NULL,
    rule_version            VARCHAR(64)     NOT NULL,
    price_book_version      VARCHAR(64)     NOT NULL,
    status                  VARCHAR(32)     NOT NULL CHECK (status IN ('DRAFT', 'PROMOTED', 'ACTIVE', 'RETIRED')),
    author_id               VARCHAR(128)    NOT NULL,
    approver_id             VARCHAR(128),
    list_price_multiplier   NUMERIC(10, 6)  NOT NULL DEFAULT 1.000000 CHECK (list_price_multiplier > 0),
    release_digest_sha256   VARCHAR(128)    NOT NULL,
    idempotency_key         VARCHAR(128),
    published_at            TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    activated_at            TIMESTAMPTZ,
    retired_at              TIMESTAMPTZ,
    CONSTRAINT uq_commercial_releases_tenant_env_key
        UNIQUE (tenant_id, environment, release_key),
    CONSTRAINT chk_commercial_releases_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_commercial_releases_env_not_blank
        CHECK (length(btrim(environment)) > 0),
    CONSTRAINT chk_commercial_releases_key_not_blank
        CHECK (length(btrim(release_key)) > 0)
);

CREATE UNIQUE INDEX uq_commercial_releases_one_active
    ON commercial_releases (tenant_id, environment)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_commercial_releases_tenant_env_status
    ON commercial_releases (tenant_id, environment, status);

CREATE TABLE commercial_release_transitions (
    id                          UUID            PRIMARY KEY,
    tenant_id                   VARCHAR(64)     NOT NULL,
    environment                 VARCHAR(32)     NOT NULL,
    release_key                 VARCHAR(64)     NOT NULL,
    previous_active_release_key VARCHAR(64),
    transition_type             VARCHAR(32)     NOT NULL CHECK (transition_type IN ('PUBLISH', 'PROMOTE', 'ROLLBACK')),
    actor_id                    VARCHAR(128)    NOT NULL,
    idempotency_key             VARCHAR(128)    NOT NULL,
    created_at                  TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_commercial_release_transitions_idem
        UNIQUE (tenant_id, environment, idempotency_key)
);

CREATE INDEX idx_commercial_release_transitions_tenant_env_created
    ON commercial_release_transitions (tenant_id, environment, created_at DESC);

CREATE OR REPLACE FUNCTION quote.reject_release_transition_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'quote.commercial_release_transitions is append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_commercial_release_transitions_no_update
    BEFORE UPDATE ON commercial_release_transitions
    FOR EACH ROW EXECUTE FUNCTION quote.reject_release_transition_mutation();

CREATE TRIGGER trg_commercial_release_transitions_no_delete
    BEFORE DELETE ON commercial_release_transitions
    FOR EACH ROW EXECUTE FUNCTION quote.reject_release_transition_mutation();

CREATE TABLE quote_revision_release_bindings (
    id                          UUID            PRIMARY KEY,
    tenant_id                   VARCHAR(64)     NOT NULL,
    quote_number                VARCHAR(64)     NOT NULL,
    revision_number             INTEGER         NOT NULL CHECK (revision_number >= 1),
    environment                 VARCHAR(32)     NOT NULL,
    release_key                 VARCHAR(64)     NOT NULL,
    catalog_version             VARCHAR(64)     NOT NULL,
    bundle_version              VARCHAR(64)     NOT NULL,
    schema_version              VARCHAR(64)     NOT NULL,
    rule_version                VARCHAR(64)     NOT NULL,
    price_book_version          VARCHAR(64)     NOT NULL,
    calculation_digest          VARCHAR(128)    NOT NULL,
    pinned_net_amount           NUMERIC(18, 2)  NOT NULL,
    currency                    VARCHAR(16)     NOT NULL,
    quote_valid_until           DATE            NOT NULL,
    price_guarantee_ends_at     DATE            NOT NULL,
    approval_refresh_required   BOOLEAN         NOT NULL DEFAULT FALSE,
    bound_at                    TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_quote_rev_release_bindings_rev
        UNIQUE (tenant_id, quote_number, revision_number)
);

CREATE INDEX idx_quote_rev_release_bindings_tenant_quote
    ON quote_revision_release_bindings (tenant_id, quote_number, revision_number DESC);

CREATE TABLE continuation_relationship_decisions (
    id                      UUID            PRIMARY KEY,
    tenant_id               VARCHAR(64)     NOT NULL,
    continuation_id         VARCHAR(128)    NOT NULL,
    line_number             INTEGER         NOT NULL CHECK (line_number >= 1),
    source_sku              VARCHAR(128)    NOT NULL,
    target_sku              VARCHAR(128)    NOT NULL,
    lifecycle_intent        VARCHAR(32)     NOT NULL,
    relationship_type       VARCHAR(32),
    relationship_version    VARCHAR(64),
    decision                VARCHAR(32)     NOT NULL CHECK (decision IN ('ALLOWED_SAME_SKU', 'ALLOWED_SUCCESSOR', 'REJECTED')),
    reason_code             VARCHAR(128),
    decided_at              TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_continuation_rel_decisions_line
        UNIQUE (tenant_id, continuation_id, line_number)
);

CREATE INDEX idx_continuation_rel_decisions_tenant_cont
    ON continuation_relationship_decisions (tenant_id, continuation_id);

CREATE TABLE amendment_mapping_disputes (
    id                                      UUID            PRIMARY KEY,
    tenant_id                               VARCHAR(64)     NOT NULL,
    amendment_id                            VARCHAR(128)    NOT NULL,
    line_number                             INTEGER         NOT NULL CHECK (line_number >= 1),
    source_sku                              VARCHAR(128)    NOT NULL,
    proposed_target_sku                     VARCHAR(128)    NOT NULL,
    resolved_target_sku                     VARCHAR(128),
    mapping_version                         VARCHAR(64)     NOT NULL,
    status                                  VARCHAR(32)     NOT NULL CHECK (status IN ('MAPPED', 'CONTESTED', 'RESOLVED')),
    disputed_by                             VARCHAR(128),
    dispute_reason                          TEXT,
    resolved_by                             VARCHAR(128),
    resolution_reason                       TEXT,
    revalidated_after_resolution            BOOLEAN         NOT NULL DEFAULT FALSE,
    repriced_after_resolution               BOOLEAN         NOT NULL DEFAULT FALSE,
    approvals_refreshed_after_resolution    BOOLEAN         NOT NULL DEFAULT FALSE,
    updated_at                              TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_amendment_mapping_disputes_line
        UNIQUE (tenant_id, amendment_id, line_number)
);

CREATE INDEX idx_amendment_mapping_disputes_tenant_amendment
    ON amendment_mapping_disputes (tenant_id, amendment_id, status);

CREATE TABLE amendment_mapping_dispute_history (
    id                  UUID            PRIMARY KEY,
    tenant_id           VARCHAR(64)     NOT NULL,
    amendment_id        VARCHAR(128)    NOT NULL,
    line_number         INTEGER         NOT NULL,
    event_type          VARCHAR(32)     NOT NULL CHECK (event_type IN ('DISPUTED', 'RESOLVED', 'REVALIDATED_AND_REPRICED', 'APPLICATION_BLOCKED', 'APPLIED')),
    actor_id            VARCHAR(128)    NOT NULL,
    actor_role          VARCHAR(64)     NOT NULL,
    mapping_version     VARCHAR(64)     NOT NULL,
    previous_target_sku VARCHAR(128),
    target_sku          VARCHAR(128),
    reason              TEXT            NOT NULL,
    occurred_at         TIMESTAMPTZ     NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_amendment_mapping_dispute_history_tenant_amendment
    ON amendment_mapping_dispute_history (tenant_id, amendment_id, occurred_at ASC);

CREATE OR REPLACE FUNCTION quote.reject_dispute_history_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'quote.amendment_mapping_dispute_history is append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_amendment_mapping_dispute_history_no_update
    BEFORE UPDATE ON amendment_mapping_dispute_history
    FOR EACH ROW EXECUTE FUNCTION quote.reject_dispute_history_mutation();

CREATE TRIGGER trg_amendment_mapping_dispute_history_no_delete
    BEFORE DELETE ON amendment_mapping_dispute_history
    FOR EACH ROW EXECUTE FUNCTION quote.reject_dispute_history_mutation();
