-- DRG-574 (W23.1 / DEC-024): Perpetual licence surrender & entitlement revocation in conversions.
-- Wire ActionCode remains TERMINATE (no SURRENDER enum value). Commitment transitions to SURRENDERED
-- only on confirmed revocation evidence with replacement confirmed and effectiveAt >= not_before.

ALTER TABLE amendment_document_lines
    ADD COLUMN termination_disposition varchar(32),
    ADD COLUMN entitlement_end_date date,
    ADD COLUMN converted_from_line_ids text;

ALTER TABLE amendment_document_lines
    ADD CONSTRAINT chk_amendment_line_termination_disposition
        CHECK (termination_disposition IS NULL
            OR termination_disposition IN ('ORDINARY_TERMINATE', 'PERPETUAL_SURRENDER')),
    ADD CONSTRAINT chk_amendment_line_perpetual_surrender_end_date
        CHECK (termination_disposition IS DISTINCT FROM 'PERPETUAL_SURRENDER'
            OR entitlement_end_date IS NOT NULL);

CREATE TABLE perpetual_licence_surrenders (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    contract_id uuid NOT NULL REFERENCES contracts (id),
    document_id uuid NOT NULL REFERENCES amendment_documents (id),
    source_line_id uuid NOT NULL,
    action_code varchar(32) NOT NULL DEFAULT 'TERMINATE'
        CHECK (action_code = 'TERMINATE'),
    termination_disposition varchar(32) NOT NULL DEFAULT 'PERPETUAL_SURRENDER'
        CHECK (termination_disposition = 'PERPETUAL_SURRENDER'),
    entitlement_end_date date NOT NULL,
    converted_from_line_ids text,
    commitment_status varchar(32) NOT NULL
        CHECK (commitment_status IN ('ACTIVE', 'SURRENDER_PENDING', 'SURRENDERED')),
    revoke_status varchar(32) NOT NULL
        CHECK (revoke_status IN ('SCHEDULED', 'CONFIRMED')),
    not_before date NOT NULL,
    replacement_confirmed boolean NOT NULL DEFAULT false,
    revocation_evidence_ref varchar(255),
    revoked_at timestamptz,
    revoked_by varchar(255),
    created_at timestamptz NOT NULL DEFAULT NOW(),
    created_by varchar(255) NOT NULL,
    updated_at timestamptz,
    updated_by varchar(255),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT uq_perpetual_licence_surrenders_tenant_doc_line
        UNIQUE (tenant_id, document_id, source_line_id),
    CONSTRAINT chk_perpetual_licence_surrenders_not_before_eq_end
        CHECK (not_before = entitlement_end_date),
    CONSTRAINT chk_perpetual_licence_surrenders_confirmed_invariants
        CHECK (commitment_status <> 'SURRENDERED'
            OR (revoke_status = 'CONFIRMED'
                AND replacement_confirmed = true
                AND revocation_evidence_ref IS NOT NULL
                AND length(btrim(revocation_evidence_ref)) > 0
                AND revoked_at IS NOT NULL)),
    CONSTRAINT chk_perpetual_licence_surrenders_created_by_valid
        CHECK (length(btrim(created_by)) > 0 AND lower(btrim(created_by)) <> 'system')
);

CREATE INDEX idx_perpetual_licence_surrenders_tenant_contract
    ON perpetual_licence_surrenders (tenant_id, contract_id);
