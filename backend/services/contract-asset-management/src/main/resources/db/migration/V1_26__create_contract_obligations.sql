-- DRG-463 / BC-07-06. Contractual obligations (SLAs and deliverables) on a contract.
-- Expand-only. Next free CAM Flyway slot when the PR was opened (main tip V1_25); may need renumbering at merge.
-- Rollback: db/rollback/V1_26__drop_contract_obligations.sql

CREATE TABLE contract_obligations (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    contract_id uuid NOT NULL REFERENCES contracts (id),
    obligation_type varchar(20) NOT NULL,
    title varchar(255) NOT NULL,
    description varchar(2000),
    due_date date,
    status varchar(20) NOT NULL,
    fulfilled_at timestamptz,
    fulfilled_by varchar(255),
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by varchar(255) NOT NULL,
    updated_at timestamptz,
    updated_by varchar(255),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT chk_contract_obligations_type CHECK (obligation_type IN ('SLA', 'DELIVERABLE')),
    CONSTRAINT chk_contract_obligations_status CHECK (status IN ('OPEN', 'FULFILLED', 'BREACHED')),
    CONSTRAINT chk_contract_obligations_fulfilment CHECK (
        (status = 'FULFILLED' AND fulfilled_at IS NOT NULL AND fulfilled_by IS NOT NULL)
        OR (status <> 'FULFILLED' AND fulfilled_at IS NULL AND fulfilled_by IS NULL)
    )
);

CREATE INDEX idx_contract_obligations_tenant_contract ON contract_obligations (tenant_id, contract_id);
