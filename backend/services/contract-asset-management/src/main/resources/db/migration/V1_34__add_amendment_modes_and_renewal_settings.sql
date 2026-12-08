-- DRG-592 (Amendment modes + contract precedence) & DRG-596 (Per-contract renewal automation settings + append-only audit).
-- Strictly additive migration (no hardcoded SET search_path, matching CAM V1_29..V1_33).
-- Manual non-cascading rollback: db/rollback/V1_34__revert_amendment_modes_and_renewal_settings.sql

ALTER TABLE amendment_documents
    ADD COLUMN amendment_mode varchar(32) NOT NULL DEFAULT 'AMEND_IN_PLACE',
    ADD CONSTRAINT chk_amendment_documents_mode CHECK (amendment_mode IN ('AMEND_IN_PLACE', 'NEW_CONTRACT'));

ALTER TABLE contracts
    ADD COLUMN precedence_flag boolean NOT NULL DEFAULT false;

CREATE INDEX idx_contracts_precedence_true
    ON contracts (tenant_id, customer_account_id)
    WHERE precedence_flag = true;

CREATE TABLE contract_renewal_settings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    contract_id uuid NOT NULL REFERENCES contracts (id),
    auto_renew_enabled boolean NOT NULL DEFAULT false,
    auto_kickoff_enabled boolean NOT NULL DEFAULT false,
    auto_kickoff_lead_days integer NOT NULL DEFAULT 90,
    notice_period_days integer,
    created_at timestamptz NOT NULL DEFAULT now(),
    created_by varchar(255) NOT NULL,
    updated_at timestamptz,
    updated_by varchar(255),
    version integer NOT NULL DEFAULT 0,
    CONSTRAINT uq_contract_renewal_settings_contract UNIQUE (tenant_id, contract_id),
    CONSTRAINT chk_contract_renewal_lead_days CHECK (auto_kickoff_lead_days BETWEEN 1 AND 365),
    CONSTRAINT chk_contract_renewal_notice_days CHECK (notice_period_days IS NULL OR notice_period_days >= 0)
);

CREATE TABLE contract_renewal_settings_audit (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id uuid NOT NULL,
    contract_id uuid NOT NULL REFERENCES contracts (id),
    event_type varchar(32) NOT NULL,
    actor_id varchar(128) NOT NULL,
    previous_state_json text,
    new_state_json text,
    reason text,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX idx_contract_renewal_settings_audit_contract
    ON contract_renewal_settings_audit (tenant_id, contract_id, created_at);

CREATE FUNCTION reject_contract_renewal_settings_audit_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'contract_renewal_settings_audit is append-only (op=%)', TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER trg_contract_renewal_settings_audit_immutable
    BEFORE UPDATE OR DELETE ON contract_renewal_settings_audit
    FOR EACH ROW
    EXECUTE FUNCTION reject_contract_renewal_settings_audit_mutation();
