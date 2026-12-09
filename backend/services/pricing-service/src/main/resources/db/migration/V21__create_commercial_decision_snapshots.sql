SET search_path TO pricing;

-- DRG-612 (W22.1 / DEC-024): pricing-owned append-only commercial decision snapshots store.
-- One immutable confirmed snapshot per priced continuation line; preview/simulate paths never write here.
-- UPDATE, DELETE, and TRUNCATE are prohibited at the database layer (SQLSTATE 42501).
CREATE TABLE commercial_decision_snapshots (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL,
    quote_id VARCHAR(128) NOT NULL,
    quote_line_id VARCHAR(128) NOT NULL,
    policy_id VARCHAR(128) NOT NULL,
    policy_version VARCHAR(64) NOT NULL,
    pricing_mode VARCHAR(64) NOT NULL,
    schedule_revision BIGINT NOT NULL,
    currency_code VARCHAR(3) NOT NULL,
    confirmed_unit_price NUMERIC(19,4) NOT NULL,
    confirmed_extended_amount NUMERIC(19,4) NOT NULL,
    inputs_json JSONB NOT NULL,
    outputs_json JSONB NOT NULL,
    explanations_json JSONB NOT NULL,
    snapshot_digest VARCHAR(64) NOT NULL,
    actor_id VARCHAR(255) NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    retention_until TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_commercial_decision_snapshots_tenant_idem
        UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT chk_commercial_decision_snapshots_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_commercial_decision_snapshots_idem_not_blank
        CHECK (length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_commercial_decision_snapshots_currency_format
        CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_commercial_decision_snapshots_digest_format
        CHECK (snapshot_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_commercial_decision_snapshots_actor_valid
        CHECK (length(btrim(actor_id)) > 0 AND lower(btrim(actor_id)) <> 'system'),
    CONSTRAINT chk_commercial_decision_snapshots_retention_after_confirm
        CHECK (retention_until > confirmed_at)
);

CREATE INDEX idx_commercial_decision_snapshots_tenant_quote
    ON commercial_decision_snapshots (tenant_id, quote_id, quote_line_id);

CREATE OR REPLACE FUNCTION reject_commercial_decision_snapshot_mutation()
RETURNS TRIGGER
AS $$
BEGIN
    RAISE EXCEPTION 'commercial_decision_snapshots is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_commercial_decision_snapshots_no_update_delete
    BEFORE UPDATE OR DELETE ON commercial_decision_snapshots
    FOR EACH ROW
    EXECUTE FUNCTION reject_commercial_decision_snapshot_mutation();

CREATE TRIGGER trg_commercial_decision_snapshots_no_truncate
    BEFORE TRUNCATE ON commercial_decision_snapshots
    FOR EACH STATEMENT
    EXECUTE FUNCTION reject_commercial_decision_snapshot_mutation();
