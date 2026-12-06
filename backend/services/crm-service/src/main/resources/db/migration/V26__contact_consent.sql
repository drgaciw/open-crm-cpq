-- DRG-308 / BC-19-04: consent and privacy record for contacts (RecordConsent, RevokeConsent).
--
-- Additive: one new table. No existing row is read, changed or backfilled.
--
-- One row per decision. RecordConsent appends GRANTED, RevokeConsent appends REVOKED. The current state of a
-- (tenant, contact, purpose) is its newest row by id. Rows are never updated or deleted; a trigger enforces that
-- independent of the JPA mapping, the same way V20 protects audit_entries. The table is its own audit trail:
-- who (principal), when (occurred_at), how (source) and what (purpose, status).
--
-- Tenant: tenant_id is the verified JWT tid (DRG-632 interim, as crm_fact). Contacts have no tenant column yet
-- (DRG-306 / ADR-036 Proposed), so every read and revoke is scoped by this column, not by contact ownership.
--
-- Purpose and source are lower-case keys, not a closed list: the purpose vocabulary is an owner decision.
--
-- Erasure: the delete trigger also blocks a hard purge of these rows. ADR-033 / BC-20-05 purge and retention
-- must decide how consent evidence is erased; this migration does not.

SET search_path TO crm;

CREATE TABLE contact_consent (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128) NOT NULL,
    contact_id BIGINT NOT NULL REFERENCES contacts (id),
    purpose VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    source VARCHAR(100) NOT NULL,
    principal VARCHAR(255) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_contact_consent_status CHECK (status IN ('GRANTED', 'REVOKED')),
    CONSTRAINT ck_contact_consent_purpose CHECK (purpose ~ '^[a-z][a-z0-9_.-]{0,63}$'),
    CONSTRAINT ck_contact_consent_source CHECK (source ~ '^[a-z][a-z0-9_.:-]{0,99}$'),
    CONSTRAINT ck_contact_consent_tenant CHECK (length(btrim(tenant_id)) > 0)
);

CREATE INDEX idx_contact_consent_current ON contact_consent (tenant_id, contact_id, purpose, id DESC);

CREATE FUNCTION reject_contact_consent_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'contact_consent is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_contact_consent_no_update
    BEFORE UPDATE ON contact_consent
    FOR EACH ROW EXECUTE FUNCTION reject_contact_consent_mutation();

CREATE TRIGGER trg_contact_consent_no_delete
    BEFORE DELETE ON contact_consent
    FOR EACH ROW EXECUTE FUNCTION reject_contact_consent_mutation();

COMMENT ON TABLE contact_consent IS
    'DRG-308: append-only consent ledger. Newest row per (tenant_id, contact_id, purpose) is the current state.';
COMMENT ON COLUMN contact_consent.status IS 'GRANTED (RecordConsent) or REVOKED (RevokeConsent).';
COMMENT ON COLUMN contact_consent.source IS 'How the decision was captured, for example web_form or unsubscribe_link.';
COMMENT ON COLUMN contact_consent.principal IS 'Actor that recorded the decision (CurrentActor id).';
