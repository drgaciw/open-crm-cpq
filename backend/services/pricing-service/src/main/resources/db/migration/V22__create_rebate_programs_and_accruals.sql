SET search_path TO pricing;

-- DRG-499 (BC-16-04): tenant-scoped rebate programs and append-only rebate accruals ledger.
-- Each program is single-currency (ISO 4217). Accruals are immutable (UPDATE/DELETE/TRUNCATE rejected with SQLSTATE 42501)
-- and idempotent per (tenant_id, program_id, idempotency_key).

CREATE TABLE rebate_programs (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    partner_id VARCHAR(128) NOT NULL,
    program_code VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    rebate_type VARCHAR(32) NOT NULL,
    rate_pct NUMERIC(10,4),
    tiers_json JSONB,
    effective_from DATE NOT NULL,
    effective_to DATE,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_by VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_rebate_programs_tenant_code
        UNIQUE (tenant_id, program_code),
    CONSTRAINT chk_rebate_programs_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_rebate_programs_partner_not_blank
        CHECK (length(btrim(partner_id)) > 0),
    CONSTRAINT chk_rebate_programs_code_not_blank
        CHECK (length(btrim(program_code)) > 0),
    CONSTRAINT chk_rebate_programs_currency_format
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_rebate_programs_type
        CHECK (rebate_type IN ('PERCENT_OF_NET', 'TIERED_VOLUME', 'FLAT_PER_CONTRACT')),
    CONSTRAINT chk_rebate_programs_status
        CHECK (status IN ('DRAFT', 'ACTIVE', 'PAUSED', 'EXPIRED')),
    CONSTRAINT chk_rebate_programs_effective_window
        CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT chk_rebate_programs_rate_non_negative
        CHECK (rate_pct IS NULL OR rate_pct >= 0),
    CONSTRAINT chk_rebate_programs_actor_valid
        CHECK (length(btrim(created_by)) > 0 AND lower(btrim(created_by)) <> 'system')
);

CREATE INDEX idx_rebate_programs_tenant_partner
    ON rebate_programs (tenant_id, partner_id);

CREATE INDEX idx_rebate_programs_tenant_status
    ON rebate_programs (tenant_id, status);

CREATE TABLE rebate_accruals (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    program_id UUID NOT NULL REFERENCES rebate_programs (id),
    partner_id VARCHAR(128) NOT NULL,
    contract_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    eligible_amount NUMERIC(19,4) NOT NULL,
    accrued_amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    applied_rate_pct NUMERIC(10,4) NOT NULL,
    accrued_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    recorded_by VARCHAR(255) NOT NULL,
    CONSTRAINT uq_rebate_accruals_tenant_program_idem
        UNIQUE (tenant_id, program_id, idempotency_key),
    CONSTRAINT chk_rebate_accruals_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_rebate_accruals_partner_not_blank
        CHECK (length(btrim(partner_id)) > 0),
    CONSTRAINT chk_rebate_accruals_contract_not_blank
        CHECK (length(btrim(contract_id)) > 0),
    CONSTRAINT chk_rebate_accruals_idem_not_blank
        CHECK (length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_rebate_accruals_currency_format
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_rebate_accruals_eligible_non_negative
        CHECK (eligible_amount >= 0),
    CONSTRAINT chk_rebate_accruals_accrued_non_negative
        CHECK (accrued_amount >= 0),
    CONSTRAINT chk_rebate_accruals_rate_non_negative
        CHECK (applied_rate_pct >= 0),
    CONSTRAINT chk_rebate_accruals_actor_valid
        CHECK (length(btrim(recorded_by)) > 0 AND lower(btrim(recorded_by)) <> 'system')
);

CREATE INDEX idx_rebate_accruals_tenant_partner_currency
    ON rebate_accruals (tenant_id, partner_id, currency);

CREATE INDEX idx_rebate_accruals_tenant_program
    ON rebate_accruals (tenant_id, program_id);

CREATE OR REPLACE FUNCTION reject_rebate_accrual_mutation()
RETURNS TRIGGER
AS $$
BEGIN
    RAISE EXCEPTION 'rebate_accruals is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_rebate_accruals_no_update_delete
    BEFORE UPDATE OR DELETE ON rebate_accruals
    FOR EACH ROW
    EXECUTE FUNCTION reject_rebate_accrual_mutation();

CREATE TRIGGER trg_rebate_accruals_no_truncate
    BEFORE TRUNCATE ON rebate_accruals
    FOR EACH STATEMENT
    EXECUTE FUNCTION reject_rebate_accrual_mutation();
