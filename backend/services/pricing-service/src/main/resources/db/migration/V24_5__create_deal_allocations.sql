-- Rollback: db/rollback/V24_5__drop_deal_allocations.sql
-- Manual only, after disabling allocation and confirming the table is empty.
-- DRG-1059. A reversal consumes the accepted commercial snapshot; it never recalculates it.
CREATE TABLE pricing.deal_allocations (
    tenant_id TEXT NOT NULL CHECK (btrim(tenant_id) <> ''),
    quote_id TEXT NOT NULL CHECK (btrim(quote_id) <> ''),
    digest TEXT NOT NULL CHECK (digest ~ '^[a-f0-9]{64}$'),
    allocation JSONB NOT NULL,
    accepted_by TEXT NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reversed_by TEXT,
    reversed_at TIMESTAMPTZ,
    PRIMARY KEY (tenant_id, digest),
    CHECK ((reversed_by IS NULL) = (reversed_at IS NULL))
);

-- Repricing must not stack a second concession on top of an active one.
CREATE UNIQUE INDEX uq_active_deal_allocation
    ON pricing.deal_allocations (tenant_id, quote_id) WHERE reversed_at IS NULL;
