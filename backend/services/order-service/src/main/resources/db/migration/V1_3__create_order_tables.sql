-- =====================================================
-- Flyway Migration V1_3: Order & OrderLine Tables (DRG-464 / BC-08-01)
-- =====================================================
-- Authoritative order aggregate owned exclusively by order-service in schema `orders` (ADR-008, ADR-024).
-- Enforces UNIQUE NULLS NOT DISTINCT (tenant_id, source_type, source_id, source_amendment_no) on PostgreSQL 16
-- so (QUOTE, quoteId, 0) is idempotent even when tenant_id is NULL (service/dev token), while reserving
-- (CONTRACT, contractId, amendmentNo) for future BC-07 amendments without breaking multi-amendment contracts.
--
-- Rollback: db/rollback/V1_3__drop_order_tables.sql (manual, never on the Flyway location).
-- =====================================================

CREATE TABLE IF NOT EXISTS orders.orders (
    id                  UUID           PRIMARY KEY,
    tenant_id           VARCHAR(128),
    source_type         VARCHAR(32)    NOT NULL,
    source_id           VARCHAR(128)   NOT NULL,
    source_amendment_no INTEGER        NOT NULL DEFAULT 0,
    customer_id         VARCHAR(128),
    currency_code       VARCHAR(16),
    total_amount        NUMERIC(19, 4),
    state               VARCHAR(32)    NOT NULL,
    hold_reason         VARCHAR(64),
    pre_hold_state      VARCHAR(32),
    version             BIGINT         NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    cancelled_at        TIMESTAMPTZ,
    cancel_reason       TEXT,
    CONSTRAINT uq_orders_source UNIQUE NULLS NOT DISTINCT (tenant_id, source_type, source_id, source_amendment_no),
    CONSTRAINT ck_orders_source_type CHECK (source_type IN ('QUOTE', 'CONTRACT')),
    CONSTRAINT ck_orders_source_amendment_no CHECK (source_amendment_no >= 0),
    CONSTRAINT ck_orders_state CHECK (
        state IN ('SUBMITTED', 'ON_HOLD', 'DECOMPOSED', 'IN_FULFILLMENT', 'NEEDS_ATTENTION', 'FULFILLED', 'CANCELLED')
    ),
    CONSTRAINT ck_orders_pre_hold_state CHECK (
        pre_hold_state IS NULL OR pre_hold_state IN ('SUBMITTED', 'DECOMPOSED', 'IN_FULFILLMENT')
    )
);

CREATE INDEX IF NOT EXISTS idx_orders_tenant_state
    ON orders.orders (tenant_id, state);

CREATE INDEX IF NOT EXISTS idx_orders_source_lookup
    ON orders.orders (source_type, source_id, source_amendment_no);

COMMENT ON TABLE orders.orders IS 'DRG-464 / ADR-024: authoritative Order aggregate owned by order-service.';

CREATE TABLE IF NOT EXISTS orders.order_lines (
    id                  UUID           PRIMARY KEY,
    order_id            UUID           NOT NULL REFERENCES orders.orders (id),
    tenant_id           VARCHAR(128),
    line_no             INTEGER        NOT NULL,
    source_line_uuid    VARCHAR(128),
    product_external_id VARCHAR(128),
    product_name        VARCHAR(255),
    quantity            INTEGER        NOT NULL DEFAULT 1,
    unit_price          NUMERIC(19, 4),
    net_amount          NUMERIC(19, 4),
    state               VARCHAR(32)    NOT NULL,
    version             BIGINT         NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ    NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_order_lines_order_line_no UNIQUE (order_id, line_no),
    CONSTRAINT ck_order_lines_line_no CHECK (line_no >= 1),
    CONSTRAINT ck_order_lines_quantity CHECK (quantity >= 0),
    CONSTRAINT ck_order_lines_state CHECK (
        state IN ('PENDING', 'DISPATCHED', 'DELIVERED', 'FAILED', 'COMPENSATED', 'CANCELLED')
    )
);

CREATE INDEX IF NOT EXISTS idx_order_lines_order_id
    ON orders.order_lines (order_id);

COMMENT ON TABLE orders.order_lines IS 'DRG-464 / ADR-024: OrderLine rows mapped 1:1 to QuoteAccepted.lineItems.';
