-- =====================================================
-- Flyway Migration V1_9: Sandbox Fulfillment Checks & Invoice/Credit Reconciliation
-- (DRG-315 A8.2 / BC-18-02 + DRG-1062 N6-AC1..AC3 / BC-17-06)
-- =====================================================
-- Rollback: db/rollback/R1_9__sandbox_fulfillment_checks_and_invoice_reconciliation.sql
-- (manual, explicit-order, zero CASCADE, outside db/migration/).
-- =====================================================

CREATE TABLE IF NOT EXISTS orders.fulfillment_sku_mappings (
    id                   UUID         PRIMARY KEY,
    tenant_id            VARCHAR(128) NOT NULL,
    sku_code             VARCHAR(128) NOT NULL,
    delivery_model       VARCHAR(32)  NOT NULL,
    target_system        VARCHAR(64)  NOT NULL,
    fulfillment_template VARCHAR(128) NOT NULL,
    active               BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_fulfillment_sku_mappings_tenant_sku UNIQUE (tenant_id, sku_code),
    CONSTRAINT ck_fulfillment_sku_mappings_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_fulfillment_sku_mappings_sku CHECK (length(btrim(sku_code)) > 0),
    CONSTRAINT ck_fulfillment_sku_mappings_delivery CHECK (delivery_model IN ('SAAS', 'ON_PREM', 'HYBRID')),
    CONSTRAINT ck_fulfillment_sku_mappings_target CHECK (length(btrim(target_system)) > 0),
    CONSTRAINT ck_fulfillment_sku_mappings_template CHECK (length(btrim(fulfillment_template)) > 0)
);

CREATE INDEX IF NOT EXISTS idx_fulfillment_sku_mappings_tenant_active
    ON orders.fulfillment_sku_mappings (tenant_id, active, sku_code);

COMMENT ON TABLE orders.fulfillment_sku_mappings IS
    'DRG-315 A8.2: Tenant-scoped active SKU-to-fulfillment-system mappings for pre-promotion checks and runtime handoff gating.';

CREATE TABLE IF NOT EXISTS orders.fulfillment_handoff_effects (
    id               UUID         PRIMARY KEY,
    tenant_id        VARCHAR(128) NOT NULL,
    order_id         UUID         NOT NULL,
    sku_code         VARCHAR(128) NOT NULL,
    target_system    VARCHAR(64)  NOT NULL,
    business_key     VARCHAR(255) NOT NULL,
    payload_digest   VARCHAR(128) NOT NULL,
    replay_count     INTEGER      NOT NULL DEFAULT 1,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    last_replayed_at TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_fulfillment_handoff_effects_target_key UNIQUE (tenant_id, target_system, business_key),
    CONSTRAINT ck_fulfillment_handoff_effects_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_fulfillment_handoff_effects_sku CHECK (length(btrim(sku_code)) > 0),
    CONSTRAINT ck_fulfillment_handoff_effects_target CHECK (length(btrim(target_system)) > 0),
    CONSTRAINT ck_fulfillment_handoff_effects_bkey CHECK (length(btrim(business_key)) > 0),
    CONSTRAINT ck_fulfillment_handoff_effects_replay CHECK (replay_count >= 1)
);

CREATE INDEX IF NOT EXISTS idx_fulfillment_handoff_effects_order
    ON orders.fulfillment_handoff_effects (tenant_id, order_id);

COMMENT ON TABLE orders.fulfillment_handoff_effects IS
    'DRG-315 A8.2: Idempotent downstream fulfillment handoff effects ensuring at most 1 effect per (tenant_id, target_system, business_key).';

CREATE TABLE IF NOT EXISTS orders.reconciliation_events (
    id                    UUID           PRIMARY KEY,
    tenant_id             VARCHAR(128)   NOT NULL,
    reconciliation_key    VARCHAR(255)   NOT NULL,
    event_id              VARCHAR(128)   NOT NULL,
    event_type            VARCHAR(32)    NOT NULL,
    variance_category     VARCHAR(32),
    amount                NUMERIC(19, 4) NOT NULL,
    currency              VARCHAR(16)    NOT NULL,
    service_window_start  DATE,
    service_window_end    DATE,
    due_date              DATE,
    source_reference_id   VARCHAR(128)   NOT NULL,
    expected_usage_amount NUMERIC(19, 4),
    occurred_at           TIMESTAMPTZ    NOT NULL,
    recorded_at           TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_reconciliation_events_tenant_event UNIQUE (tenant_id, reconciliation_key, event_id),
    CONSTRAINT ck_reconciliation_events_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_reconciliation_events_key CHECK (length(btrim(reconciliation_key)) > 0),
    CONSTRAINT ck_reconciliation_events_event_id CHECK (length(btrim(event_id)) > 0),
    CONSTRAINT ck_reconciliation_events_source_ref CHECK (length(btrim(source_reference_id)) > 0),
    CONSTRAINT ck_reconciliation_events_currency CHECK (length(btrim(currency)) > 0),
    CONSTRAINT ck_reconciliation_events_type CHECK (
        event_type IN (
            'ACCEPTED_TERM',
            'AMENDMENT',
            'ORDER',
            'INVOICE_LINE',
            'CREDIT_MEMO',
            'USAGE_RERATE',
            'OFF_INVOICE_REBATE',
            'TAX',
            'FX_ADJUSTMENT',
            'TIMING_ADJUSTMENT',
            'RATE_ADJUSTMENT'
        )
    ),
    CONSTRAINT ck_reconciliation_events_variance_category CHECK (
        variance_category IS NULL
        OR variance_category IN ('QUANTITY', 'USAGE', 'RATE', 'TIMING', 'FX', 'CREDITS', 'TAX', 'UNEXPLAINED')
    )
);

CREATE INDEX IF NOT EXISTS idx_reconciliation_events_tenant_key
    ON orders.reconciliation_events (tenant_id, reconciliation_key, event_id);

COMMENT ON TABLE orders.reconciliation_events IS
    'DRG-1062 N6: Immutable event-projection ledger linking accepted terms, amendments, orders, invoice lines, credits, usage re-rates, and off-invoice rebates.';
