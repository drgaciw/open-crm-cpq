-- DRG-511 / DRG-523 / A3.4 (W53.1): Atomic cross-replica agent spend reservations,
-- saturation/timeout reconciliation ledger, and release-identity drift quarantine columns.

CREATE TABLE ai.agent_spend_reservations (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    task_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL,
    route_key VARCHAR(128) NOT NULL,
    provider_kind VARCHAR(32) NOT NULL,
    tariff_version VARCHAR(64) NOT NULL,
    currency VARCHAR(16) NOT NULL DEFAULT 'USD',
    shared_input_tokens BIGINT NOT NULL DEFAULT 0 CHECK (shared_input_tokens >= 0),
    question_tokens BIGINT NOT NULL DEFAULT 0 CHECK (question_tokens >= 0),
    input_tokens BIGINT NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens BIGINT NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    reserved_cost_usd NUMERIC(18, 9) NOT NULL CHECK (reserved_cost_usd >= 0),
    actual_cost_usd NUMERIC(18, 9) CHECK (actual_cost_usd IS NULL OR actual_cost_usd >= 0),
    gateway_fee_usd NUMERIC(18, 9) NOT NULL DEFAULT 0 CHECK (gateway_fee_usd >= 0),
    status VARCHAR(32) NOT NULL CHECK (status IN ('RESERVED', 'SETTLED', 'UNCERTAIN_HELD', 'DENIED', 'DROPPED_SATURATION')),
    data_scope VARCHAR(64) NOT NULL,
    denial_reason VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_agent_spend_reservations_tenant_idem
        UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT chk_agent_spend_res_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_agent_spend_res_idem_not_blank
        CHECK (length(btrim(idempotency_key)) > 0)
);

CREATE INDEX idx_agent_spend_reservations_tenant_status_created
    ON ai.agent_spend_reservations (tenant_id, status, created_at DESC);

ALTER TABLE ai.decision_evaluation_runs
    ADD COLUMN IF NOT EXISTS requested_model_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS returned_model_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS approved_release_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS observed_release_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS release_quarantined BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS quarantine_reason VARCHAR(255);
