-- =====================================================
-- Flyway Migration V1_7: Change Orders & Append-Only Delivery Audit (DRG-467, DRG-468 / ADR-024, ADR-027)
-- =====================================================
-- Adds change-order linkage and fulfilled_at timestamp columns to orders.orders, and creates
-- append-only orders.delivery_audit_entries protected by BEFORE UPDATE / BEFORE DELETE triggers.
--
-- Rollback: db/rollback/V1_7__drop_change_orders_and_delivery_audit.sql (manual, explicit-order).
-- =====================================================

ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS parent_order_id UUID REFERENCES orders.orders (id),
    ADD COLUMN IF NOT EXISTS change_action   VARCHAR(24),
    ADD COLUMN IF NOT EXISTS change_reason   TEXT,
    ADD COLUMN IF NOT EXISTS fulfilled_at    TIMESTAMPTZ;

ALTER TABLE orders.orders
    ADD CONSTRAINT ck_orders_change_action CHECK (
        change_action IS NULL OR change_action IN ('ADD', 'MODIFY', 'RENEW', 'CANCEL', 'SUSPEND', 'RESUME')
    );

CREATE INDEX IF NOT EXISTS idx_orders_parent_order_id
    ON orders.orders (parent_order_id)
    WHERE parent_order_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS orders.delivery_audit_entries (
    id            UUID         PRIMARY KEY,
    tenant_id     VARCHAR(128) NOT NULL,
    order_id      UUID         NOT NULL REFERENCES orders.orders (id),
    order_line_id UUID         REFERENCES orders.order_lines (id),
    milestone     VARCHAR(40)  NOT NULL,
    actor_id      VARCHAR(128) NOT NULL,
    evidence_hash VARCHAR(64)  NOT NULL,
    detail        TEXT,
    recorded_at   TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_delivery_audit_entries_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_delivery_audit_entries_actor CHECK (length(btrim(actor_id)) > 0),
    CONSTRAINT ck_delivery_audit_entries_hash CHECK (evidence_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_delivery_audit_entries_milestone CHECK (
        milestone IN (
            'DISPATCHED',
            'PNR_CROSSED',
            'DELIVERED',
            'FAILED',
            'COMPENSATED',
            'CHANGE_ORDER_CREATED',
            'IN_FLIGHT_REVISED',
            'ORDER_FULFILLED'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_delivery_audit_entries_order
    ON orders.delivery_audit_entries (tenant_id, order_id, recorded_at ASC);

CREATE OR REPLACE FUNCTION orders.reject_delivery_audit_entries_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'delivery_audit_entries is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_delivery_audit_entries_no_update
    BEFORE UPDATE ON orders.delivery_audit_entries
    FOR EACH ROW EXECUTE FUNCTION orders.reject_delivery_audit_entries_mutation();

CREATE TRIGGER trg_delivery_audit_entries_no_delete
    BEFORE DELETE ON orders.delivery_audit_entries
    FOR EACH ROW EXECUTE FUNCTION orders.reject_delivery_audit_entries_mutation();

COMMENT ON TABLE orders.delivery_audit_entries IS
    'DRG-468 / ADR-024: Append-only delivery milestone audit entries with SHA-256 evidence hashes.';
