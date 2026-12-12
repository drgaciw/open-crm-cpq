-- Rollback: db/rollback/V1_44_3__revert_minimum_spend.sql
-- DRG-1060. One immutable evidence envelope per close, including consumption,
-- drawdowns and the SettlementReadyV1 contract. No Billing relay is enabled.
CREATE TABLE commitment_settlements (
    tenant_id UUID NOT NULL,
    agreement_id VARCHAR(255) NOT NULL,
    period_start DATE NOT NULL,
    revision INTEGER NOT NULL CHECK (revision > 0),
    settlement_id UUID NOT NULL,
    supersedes UUID,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- Preserve the exact decimal representation for equality on replay.
    evidence JSON NOT NULL,
    PRIMARY KEY (tenant_id, agreement_id, period_start, revision),
    UNIQUE (tenant_id, settlement_id),
    UNIQUE (tenant_id, supersedes),
    FOREIGN KEY (tenant_id, supersedes) REFERENCES commitment_settlements (tenant_id, settlement_id),
    CHECK ((revision = 1) = (supersedes IS NULL))
);

-- A grant or billed source line belongs to one tenant/agreement/period. Revisions
-- may replace that period's drawdowns, but can never turn carry into a fresh grant.
CREATE TABLE commitment_source_claims (
    tenant_id UUID NOT NULL,
    kind VARCHAR(8) NOT NULL CHECK (kind IN ('GRANT', 'CHARGE')),
    source_id VARCHAR(255) NOT NULL,
    agreement_id VARCHAR(255) NOT NULL,
    period_start DATE NOT NULL,
    revision INTEGER NOT NULL,
    PRIMARY KEY (tenant_id, kind, source_id),
    FOREIGN KEY (tenant_id, agreement_id, period_start, revision)
        REFERENCES commitment_settlements (tenant_id, agreement_id, period_start, revision)
);
