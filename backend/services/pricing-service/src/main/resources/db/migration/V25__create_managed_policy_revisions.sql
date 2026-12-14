-- Rollback: db/rollback/V25__drop_managed_policy_revisions.sql
-- Manual only. Revisions are immutable history; dropping the table removes every tenant snapshot.
-- Tenant-scoped managed pricing policy revisions. Definition content cannot change.
-- Status may move DRAFT -> SUBMITTED -> APPROVED -> PUBLISHED -> SUPERSEDED,
-- and a new draft may supersede SUBMITTED or APPROVED rows for the same key.
SET search_path TO pricing;

CREATE TABLE managed_policy_revisions (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    policy_key VARCHAR(200) NOT NULL,
    version INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL,
    definition_json JSONB NOT NULL,
    digest TEXT NOT NULL,
    author VARCHAR(255) NOT NULL,
    approver VARCHAR(255),
    effective_date DATE NOT NULL,
    expiration_date DATE,
    region VARCHAR(128),
    segment VARCHAR(128),
    deal_type VARCHAR(128),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_managed_policy_tenant_key_version UNIQUE (tenant_id, policy_key, version),
    CONSTRAINT chk_managed_policy_tenant_not_blank CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_managed_policy_key_not_blank CHECK (length(btrim(policy_key)) > 0),
    CONSTRAINT chk_managed_policy_version_positive CHECK (version > 0),
    CONSTRAINT chk_managed_policy_status CHECK (
        status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'PUBLISHED', 'SUPERSEDED')),
    CONSTRAINT chk_managed_policy_digest_not_blank CHECK (length(btrim(digest)) > 0),
    CONSTRAINT chk_managed_policy_author_human CHECK (
        length(btrim(author)) > 0 AND lower(btrim(author)) <> 'system'),
    CONSTRAINT chk_managed_policy_approver_human CHECK (
        approver IS NULL OR (length(btrim(approver)) > 0 AND lower(btrim(approver)) <> 'system')),
    CONSTRAINT chk_managed_policy_approver_distinct CHECK (
        approver IS NULL OR lower(btrim(approver)) <> lower(btrim(author))),
    CONSTRAINT chk_managed_policy_dates CHECK (
        expiration_date IS NULL OR expiration_date > effective_date)
);

CREATE INDEX idx_managed_policy_tenant_status
    ON managed_policy_revisions (tenant_id, status);

CREATE INDEX idx_managed_policy_tenant_key
    ON managed_policy_revisions (tenant_id, policy_key);

CREATE OR REPLACE FUNCTION reject_managed_policy_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' OR TG_OP = 'TRUNCATE' THEN
        RAISE EXCEPTION 'managed_policy_revisions history is immutable; % is prohibited', TG_OP
            USING ERRCODE = '42501';
    END IF;

    IF NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
        OR NEW.policy_key IS DISTINCT FROM OLD.policy_key
        OR NEW.version IS DISTINCT FROM OLD.version
        OR NEW.definition_json IS DISTINCT FROM OLD.definition_json
        OR NEW.digest IS DISTINCT FROM OLD.digest
        OR NEW.author IS DISTINCT FROM OLD.author
        OR NEW.effective_date IS DISTINCT FROM OLD.effective_date
        OR NEW.expiration_date IS DISTINCT FROM OLD.expiration_date
        OR NEW.region IS DISTINCT FROM OLD.region
        OR NEW.segment IS DISTINCT FROM OLD.segment
        OR NEW.deal_type IS DISTINCT FROM OLD.deal_type
        OR NEW.id IS DISTINCT FROM OLD.id
        OR NEW.created_at IS DISTINCT FROM OLD.created_at
    THEN
        RAISE EXCEPTION 'managed policy revision content is immutable'
            USING ERRCODE = '42501';
    END IF;

    IF NOT (
        (OLD.status = 'DRAFT' AND NEW.status = 'SUBMITTED')
        OR (OLD.status = 'SUBMITTED' AND NEW.status IN ('APPROVED', 'SUPERSEDED'))
        OR (OLD.status = 'APPROVED' AND NEW.status IN ('PUBLISHED', 'SUPERSEDED'))
        OR (OLD.status = 'PUBLISHED' AND NEW.status = 'SUPERSEDED')
    ) THEN
        RAISE EXCEPTION 'illegal managed policy status transition from % to %', OLD.status, NEW.status
            USING ERRCODE = '42501';
    END IF;

    IF NEW.approver IS DISTINCT FROM OLD.approver THEN
        IF NOT (OLD.status = 'SUBMITTED' AND NEW.status = 'APPROVED'
            AND OLD.approver IS NULL AND NEW.approver IS NOT NULL
            AND lower(btrim(NEW.approver)) <> lower(btrim(NEW.author))) THEN
            RAISE EXCEPTION 'managed policy approver is immutable'
                USING ERRCODE = '42501';
        END IF;
    END IF;

    IF NEW.status = 'APPROVED' AND (NEW.approver IS NULL
        OR lower(btrim(NEW.approver)) = lower(btrim(NEW.author))) THEN
        RAISE EXCEPTION 'approval requires a different human'
            USING ERRCODE = '42501';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_managed_policy_guard
    BEFORE UPDATE OR DELETE ON managed_policy_revisions
    FOR EACH ROW
    EXECUTE FUNCTION reject_managed_policy_mutation();

CREATE TRIGGER trg_managed_policy_no_truncate
    BEFORE TRUNCATE ON managed_policy_revisions
    FOR EACH STATEMENT
    EXECUTE FUNCTION reject_managed_policy_mutation();
