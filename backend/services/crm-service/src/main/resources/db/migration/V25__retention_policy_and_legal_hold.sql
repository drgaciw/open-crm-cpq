-- DRG-313 / BC-20-05. Retention windows per tenant and record type, and legal holds on single CRM records.
-- New tables only: no existing table, row or trigger is changed, and nothing here deletes or purges data.
-- tenant is the verified JWT tid (as for crm_fact). CRM records themselves carry no tenant yet (ADR-036, DRG-306).
-- record_type never names audit_entries: the hash-chained audit trail is not a retention subject.
-- No seed rows. A tenant without a row for a record type uses the ADR-033 D-02 default (90 days) held in code.

CREATE TABLE retention_policy (
    id BIGSERIAL PRIMARY KEY,
    tenant VARCHAR(128) NOT NULL,
    record_type VARCHAR(32) NOT NULL,
    retention_days INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_by VARCHAR(255) NOT NULL,
    updated_at TIMESTAMPTZ,
    updated_by VARCHAR(255),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_retention_policy_record_type CHECK (record_type IN ('CONTACT', 'ORGANIZATION', 'DEAL', 'LEAD')),
    CONSTRAINT ck_retention_policy_days CHECK (retention_days BETWEEN 1 AND 3650),
    CONSTRAINT ck_retention_policy_tenant CHECK (length(btrim(tenant)) > 0),
    CONSTRAINT uq_retention_policy_tenant_type UNIQUE (tenant, record_type)
);

CREATE TABLE legal_hold (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL,
    tenant VARCHAR(128) NOT NULL,
    record_type VARCHAR(32) NOT NULL,
    record_id VARCHAR(36) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    placed_by VARCHAR(255) NOT NULL,
    placed_at TIMESTAMPTZ NOT NULL,
    released_by VARCHAR(255),
    released_at TIMESTAMPTZ,
    release_reason VARCHAR(500),
    CONSTRAINT uq_legal_hold_uuid UNIQUE (uuid),
    CONSTRAINT ck_legal_hold_record_type CHECK (record_type IN ('CONTACT', 'ORGANIZATION', 'DEAL', 'LEAD')),
    CONSTRAINT ck_legal_hold_tenant CHECK (length(btrim(tenant)) > 0),
    CONSTRAINT ck_legal_hold_reason CHECK (length(btrim(reason)) > 0),
    CONSTRAINT ck_legal_hold_release CHECK (
        (released_at IS NULL AND released_by IS NULL AND release_reason IS NULL)
        OR (released_at IS NOT NULL AND released_by IS NOT NULL
            AND release_reason IS NOT NULL AND length(btrim(release_reason)) > 0))
);

-- At most one active hold per record and tenant. Placing a second one is a no-op in LegalHoldStore.
CREATE UNIQUE INDEX uq_legal_hold_active ON legal_hold (tenant, record_type, record_id) WHERE released_at IS NULL;
CREATE INDEX idx_legal_hold_tenant_placed ON legal_hold (tenant, placed_at DESC);

-- Holds are evidence. A row is never deleted, and the only change allowed is releasing an active hold once.
CREATE FUNCTION guard_legal_hold_mutation() RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'legal_hold rows cannot be deleted';
    END IF;
    IF OLD.released_at IS NOT NULL THEN
        RAISE EXCEPTION 'a released legal hold cannot be changed';
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.uuid IS DISTINCT FROM OLD.uuid
        OR NEW.tenant IS DISTINCT FROM OLD.tenant
        OR NEW.record_type IS DISTINCT FROM OLD.record_type
        OR NEW.record_id IS DISTINCT FROM OLD.record_id
        OR NEW.reason IS DISTINCT FROM OLD.reason
        OR NEW.placed_by IS DISTINCT FROM OLD.placed_by
        OR NEW.placed_at IS DISTINCT FROM OLD.placed_at THEN
        RAISE EXCEPTION 'only the release columns of a legal hold can change';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_legal_hold_guard_update
    BEFORE UPDATE ON legal_hold
    FOR EACH ROW EXECUTE FUNCTION guard_legal_hold_mutation();

CREATE TRIGGER trg_legal_hold_guard_delete
    BEFORE DELETE ON legal_hold
    FOR EACH ROW EXECUTE FUNCTION guard_legal_hold_mutation();
