SET search_path TO pricing;

-- DRG-1027 / DRG-1030 / DRG-1031:
-- 1. Extend contracted_prices with explicit FINAL (default) vs BASE application_mode
--    and allowed_adjustments enumeration for BASE stacking.
-- 2. Create additive migration_credit_consumptions ledger for settlement deduplication.

ALTER TABLE contracted_prices
    ADD COLUMN application_mode VARCHAR(16) NOT NULL DEFAULT 'FINAL',
    ADD COLUMN allowed_adjustments TEXT,
    ADD CONSTRAINT ck_contracted_prices_application_mode
        CHECK (application_mode IN ('FINAL', 'BASE'));

CREATE TABLE migration_credit_consumptions (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    credit_ref VARCHAR(128) NOT NULL,
    source_contract_id VARCHAR(128) NOT NULL,
    target_contract_id VARCHAR(128) NOT NULL,
    consumed_amount NUMERIC(19, 4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    consumption_channel VARCHAR(64) NOT NULL,
    consumed_by VARCHAR(128) NOT NULL,
    consumed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_migration_credit_consumptions_tenant_ref UNIQUE (tenant_id, credit_ref),
    CONSTRAINT ck_migration_credit_consumptions_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_migration_credit_consumptions_ref CHECK (length(btrim(credit_ref)) > 0),
    CONSTRAINT ck_migration_credit_consumptions_amount CHECK (consumed_amount >= 0),
    CONSTRAINT ck_migration_credit_consumptions_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_migration_credit_consumptions_channel CHECK (length(btrim(consumption_channel)) > 0),
    CONSTRAINT ck_migration_credit_consumptions_by CHECK (length(btrim(consumed_by)) > 0)
);

CREATE INDEX idx_migration_credit_consumptions_tenant_source
    ON migration_credit_consumptions (tenant_id, source_contract_id);

COMMENT ON COLUMN contracted_prices.application_mode IS
    'DRG-1027 A1: FINAL (default, fixed negotiated price) or BASE (explicit stackable base permitting only allowed_adjustments).';
COMMENT ON COLUMN contracted_prices.allowed_adjustments IS
    'DRG-1027 A1: Comma-separated enumerated adjustment rule IDs or stage/kind types permitted when application_mode = BASE.';
COMMENT ON TABLE migration_credit_consumptions IS
    'DRG-1031 / Loop 3 settlement ledger ensuring single consumption per (tenant_id, credit_ref).';
