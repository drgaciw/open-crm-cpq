-- =====================================================
-- Flyway Migration V1_6: Per-Line Fulfillment Orchestrator (DRG-466 / BC-08-03 / ADR-027)
-- =====================================================
-- Adds per-line Point of No Return columns to orders.order_lines (ADR-027 D-02) and
-- creates orders.fulfillment_requests + orders.fulfillment_step_log for per-line
-- fulfillment orchestration with reverse-order compensations and NEEDS_ATTENTION parking.
--
-- Rollback: db/rollback/V1_6__drop_fulfillment_orchestrator.sql (manual, non-CASCADE).
-- =====================================================

ALTER TABLE orders.order_lines
    ADD COLUMN IF NOT EXISTS pnr_crossed_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS pnr_step       VARCHAR(64);

CREATE TABLE IF NOT EXISTS orders.fulfillment_requests (
    id             UUID         PRIMARY KEY,
    tenant_id      VARCHAR(128) NOT NULL,
    order_id       UUID         NOT NULL REFERENCES orders.orders (id),
    order_line_id  UUID         NOT NULL REFERENCES orders.order_lines (id),
    line_state     VARCHAR(32)  NOT NULL,
    current_step   VARCHAR(64),
    pnr_crossed_at TIMESTAMPTZ,
    failure_reason TEXT,
    version        BIGINT       NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_fulfillment_requests_tenant_line UNIQUE (tenant_id, order_line_id),
    CONSTRAINT ck_fulfillment_requests_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_fulfillment_requests_state CHECK (
        line_state IN ('PENDING', 'RUNNING', 'COMPENSATING', 'DELIVERED', 'COMPENSATED', 'NEEDS_ATTENTION')
    )
);

CREATE INDEX IF NOT EXISTS idx_fulfillment_requests_order
    ON orders.fulfillment_requests (tenant_id, order_id);

CREATE INDEX IF NOT EXISTS idx_fulfillment_requests_state
    ON orders.fulfillment_requests (tenant_id, line_state);

COMMENT ON TABLE orders.fulfillment_requests IS
    'DRG-466 / ADR-027: Per-line fulfillment orchestrator state with PNR tracking and optimistic locking.';

CREATE TABLE IF NOT EXISTS orders.fulfillment_step_log (
    id                     UUID         PRIMARY KEY,
    tenant_id              VARCHAR(128) NOT NULL,
    fulfillment_request_id UUID         NOT NULL REFERENCES orders.fulfillment_requests (id),
    step_name              VARCHAR(64)  NOT NULL,
    step_class             VARCHAR(32)  NOT NULL,
    direction              VARCHAR(16)  NOT NULL,
    outcome                VARCHAR(32)  NOT NULL,
    attempt                INTEGER      NOT NULL DEFAULT 1,
    detail                 TEXT,
    recorded_at            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_fulfillment_step_log_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_fulfillment_step_log_step_class CHECK (step_class IN ('COMPENSATABLE', 'PIVOT', 'RETRIABLE')),
    CONSTRAINT ck_fulfillment_step_log_direction CHECK (direction IN ('FORWARD', 'COMPENSATION')),
    CONSTRAINT ck_fulfillment_step_log_outcome CHECK (
        outcome IN ('DISPATCHED', 'SUCCEEDED', 'FAILED', 'COMPENSATED', 'NO_OP')
    ),
    CONSTRAINT ck_fulfillment_step_log_attempt CHECK (attempt >= 1)
);

CREATE INDEX IF NOT EXISTS idx_fulfillment_step_log_request
    ON orders.fulfillment_step_log (fulfillment_request_id, recorded_at ASC);

COMMENT ON TABLE orders.fulfillment_step_log IS
    'DRG-466 / ADR-027: Append-only forward and compensation step audit log per fulfillment request.';
