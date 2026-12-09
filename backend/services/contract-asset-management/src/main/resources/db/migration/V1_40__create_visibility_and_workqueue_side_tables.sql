-- DRG-595 (Visibility & Ownership) + DRG-597 (Shared Work Queues) side tables.
-- Strictly additive migration (no hardcoded schema path; zero dependency on V1_38 or V1_39).
-- Manual non-cascading rollback: db/rollback/V1_40__revert_visibility_and_workqueue_side_tables.sql

CREATE TABLE contract_owners (
    contract_id uuid PRIMARY KEY REFERENCES contracts (id),
    tenant_id uuid NOT NULL,
    owner_actor_id varchar(255),
    updated_at timestamptz NOT NULL DEFAULT NOW(),
    updated_by varchar(255) NOT NULL,
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT chk_contract_owners_owner_valid CHECK (
        owner_actor_id IS NULL
        OR (length(btrim(owner_actor_id)) > 0 AND lower(btrim(owner_actor_id)) <> 'system')
    ),
    CONSTRAINT chk_contract_owners_updated_by_valid CHECK (
        length(btrim(updated_by)) > 0 AND lower(btrim(updated_by)) <> 'system'
    )
);

CREATE INDEX idx_contract_owners_tenant_owner
    ON contract_owners (tenant_id, owner_actor_id);

CREATE TABLE contract_ownership_audit (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    contract_id uuid NOT NULL REFERENCES contracts (id),
    event_type varchar(32) NOT NULL,
    previous_owner_id varchar(255),
    new_owner_id varchar(255),
    actor_id varchar(255) NOT NULL,
    reason varchar(500),
    created_at timestamptz NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_contract_ownership_audit_event_type CHECK (
        event_type IN ('OWNER_ASSIGNED', 'OWNER_TRANSFERRED', 'ADMIN_BREAK_GLASS')
    ),
    CONSTRAINT chk_contract_ownership_audit_actor_valid CHECK (
        length(btrim(actor_id)) > 0 AND lower(btrim(actor_id)) <> 'system'
    )
);

CREATE INDEX idx_contract_ownership_audit_tenant_contract
    ON contract_ownership_audit (tenant_id, contract_id, created_at);

CREATE OR REPLACE FUNCTION reject_contract_ownership_audit_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $audit$
BEGIN
    RAISE EXCEPTION 'contract_ownership_audit is append-only (op=%)', TG_OP
        USING ERRCODE = '42501';
END;
$audit$;

CREATE TRIGGER trg_contract_ownership_audit_no_update_delete
    BEFORE UPDATE OR DELETE ON contract_ownership_audit
    FOR EACH ROW EXECUTE FUNCTION reject_contract_ownership_audit_mutation();

CREATE TRIGGER trg_contract_ownership_audit_no_truncate
    BEFORE TRUNCATE ON contract_ownership_audit
    FOR EACH STATEMENT EXECUTE FUNCTION reject_contract_ownership_audit_mutation();

CREATE TABLE amendment_queue_assignments (
    document_id uuid PRIMARY KEY REFERENCES amendment_documents (id),
    tenant_id uuid NOT NULL,
    lifecycle_change_id uuid,
    assignee_actor_id varchar(255),
    due_on date,
    updated_at timestamptz NOT NULL DEFAULT NOW(),
    updated_by varchar(255) NOT NULL,
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT chk_amendment_queue_assignments_assignee_valid CHECK (
        assignee_actor_id IS NULL
        OR (length(btrim(assignee_actor_id)) > 0 AND lower(btrim(assignee_actor_id)) <> 'system')
    ),
    CONSTRAINT chk_amendment_queue_assignments_updated_by_valid CHECK (
        length(btrim(updated_by)) > 0 AND lower(btrim(updated_by)) <> 'system'
    )
);

CREATE INDEX idx_amendment_queue_assignments_tenant_due
    ON amendment_queue_assignments (tenant_id, due_on);
