-- DRG-314 / BC-18-01: ModelVersion aggregate (ADR-040, Proposed), hosted in product-service until a later ADR
-- extracts it. A ModelVersion REFERENCES an artefact owned elsewhere (catalog, rule set, pricing procedure,
-- policy): its type, key, the owner's own version and a content hash. It never copies content.
--
-- model_versions            one row per version: tag, change set, content hash. Insert-only.
-- model_version_tags        every label on a version, including its own version_tag. Insert-only. One unique
--                           index makes a label belong to one version per (tenant, artefact).
-- model_version_activations ActivateVersion history; the newest row per (tenant, artefact, environment) is the
--                           live version (GetActiveVersion). Insert-only, so DRG-316/317 can read the history.
--
-- No foreign keys into catalog tables (DRG-314 P1). tenant_id is the interim Entra tid, as products.tenant_id
-- (DRG-632/DRG-418; ADR-036 is Proposed); the null tenant is its own bucket, hence the COALESCE in the indexes.
--
-- Insert-only is enforced here, not only in code: the trigger rejects every UPDATE and DELETE, so a content hash
-- cannot be changed after creation, even by a direct SQL session.
--
-- Rollback is manual. Flyway Community does not run undo scripts. Apply in the product schema:
--   DROP TABLE IF EXISTS model_version_activations;
--   DROP TABLE IF EXISTS model_version_tags;
--   DROP TABLE IF EXISTS model_versions;
--   DROP FUNCTION IF EXISTS model_versions_reject_change();
-- Dropping the tables loses every recorded version, tag and activation; export them first if any exist.

SET search_path TO product;

CREATE TABLE model_versions (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128),
    artefact_type VARCHAR(32) NOT NULL,
    artefact_key VARCHAR(128) NOT NULL,
    owner_version_ref VARCHAR(128) NOT NULL,
    content_hash VARCHAR(71) NOT NULL,
    version_tag VARCHAR(64) NOT NULL,
    change_set TEXT NOT NULL,
    change_summary TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_model_versions_artefact_type
        CHECK (artefact_type IN ('CATALOG', 'RULE_SET', 'PRICING_PROCEDURE', 'POLICY')),
    CONSTRAINT chk_model_versions_content_hash CHECK (content_hash ~ '^sha256:[0-9a-f]{64}$'),
    CONSTRAINT chk_model_versions_version_tag CHECK (version_tag ~ '^[A-Za-z0-9._-]{1,64}$')
);

-- P3: the same content of the same artefact is one version.
CREATE UNIQUE INDEX uq_model_versions_content
    ON model_versions (COALESCE(tenant_id, ''), artefact_type, artefact_key, content_hash);

CREATE INDEX idx_model_versions_artefact
    ON model_versions (COALESCE(tenant_id, ''), artefact_type, artefact_key);

CREATE TABLE model_version_tags (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    model_version_id BIGINT NOT NULL REFERENCES model_versions (id),
    tenant_id VARCHAR(128),
    artefact_type VARCHAR(32) NOT NULL,
    artefact_key VARCHAR(128) NOT NULL,
    tag VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_model_version_tags_tag CHECK (tag ~ '^[A-Za-z0-9._-]{1,64}$')
);

-- P4: a label is unique per (tenant, artefact) and is never moved to another version.
CREATE UNIQUE INDEX uq_model_version_tags_label
    ON model_version_tags (COALESCE(tenant_id, ''), artefact_type, artefact_key, tag);

CREATE INDEX idx_model_version_tags_version ON model_version_tags (model_version_id);

CREATE TABLE model_version_activations (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    model_version_id BIGINT NOT NULL REFERENCES model_versions (id),
    tenant_id VARCHAR(128),
    artefact_type VARCHAR(32) NOT NULL,
    artefact_key VARCHAR(128) NOT NULL,
    environment VARCHAR(32) NOT NULL,
    activated_at TIMESTAMPTZ NOT NULL,
    activated_by VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    -- P6: an open key. Which keys exist is application policy (only 'production' is seeded until DRG-315).
    CONSTRAINT chk_model_version_activations_environment CHECK (environment ~ '^[a-z0-9-]{1,32}$')
);

CREATE INDEX idx_model_version_activations_live
    ON model_version_activations (COALESCE(tenant_id, ''), artefact_type, artefact_key, environment, id DESC);

CREATE FUNCTION model_versions_reject_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is insert-only: % is not allowed (DRG-314)', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'integrity_constraint_violation';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_model_versions_insert_only
    BEFORE UPDATE OR DELETE ON model_versions
    FOR EACH ROW EXECUTE FUNCTION model_versions_reject_change();
CREATE TRIGGER trg_model_version_tags_insert_only
    BEFORE UPDATE OR DELETE ON model_version_tags
    FOR EACH ROW EXECUTE FUNCTION model_versions_reject_change();
CREATE TRIGGER trg_model_version_activations_insert_only
    BEFORE UPDATE OR DELETE ON model_version_activations
    FOR EACH ROW EXECUTE FUNCTION model_versions_reject_change();

COMMENT ON TABLE model_versions IS
    'DRG-314 / BC-18-01 ModelVersion: reference to an owner artefact (type, key, owner version) with tag, change set and immutable content hash. Insert-only.';
COMMENT ON TABLE model_version_tags IS
    'Labels on a ModelVersion (includes its own version_tag). Unique per tenant and artefact. Insert-only.';
COMMENT ON TABLE model_version_activations IS
    'ActivateVersion history. The newest row per tenant, artefact and environment is the live version. Insert-only.';
COMMENT ON COLUMN model_versions.content_hash IS 'sha256:<64 hex> over the artefact''s canonical JSON, supplied by the owner (DRG-311 label format).';
COMMENT ON COLUMN model_versions.change_set IS 'JSON array of {itemId, change: ADDED|CHANGED|REMOVED}; empty only for the first version.';
