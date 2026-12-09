-- DRG-578: Durable action-aware fulfilment decomposition evidence projection (CAM single-writer).
CREATE TABLE fulfilment_requests (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    document_id uuid NOT NULL REFERENCES amendment_documents (id),
    unit_no integer NOT NULL CHECK (unit_no >= 1),
    operation varchar(32) NOT NULL CHECK (operation IN ('PROVISION', 'MODIFY', 'EXTEND', 'REVOKE', 'REGENERATE')),
    license_model varchar(32) NOT NULL CHECK (license_model IN ('PERPETUAL', 'TERM_LICENSE', 'MAINTENANCE', 'SUBSCRIPTION')),
    action_code varchar(32) NOT NULL,
    compensatable boolean NOT NULL,
    status varchar(24) NOT NULL CHECK (status IN ('PENDING', 'SCHEDULED', 'BLOCKED', 'COMPLETED')),
    dependency_order integer NOT NULL CHECK (dependency_order >= 1),
    not_before date,
    requires_replacement_evidence boolean NOT NULL DEFAULT false,
    blocking_reason varchar(64),
    created_at timestamptz NOT NULL DEFAULT NOW(),
    created_by varchar(255) NOT NULL,
    CONSTRAINT uq_fulfilment_requests_tenant_doc_unit_op UNIQUE (tenant_id, document_id, unit_no, operation),
    CONSTRAINT chk_fulfilment_requests_non_compensatable CHECK (operation NOT IN ('REVOKE', 'REGENERATE') OR compensatable = false),
    CONSTRAINT chk_fulfilment_requests_created_by CHECK (length(btrim(created_by)) > 0 AND lower(btrim(created_by)) <> 'system')
);

CREATE INDEX idx_fulfilment_requests_tenant_document
    ON fulfilment_requests (tenant_id, document_id, dependency_order);
