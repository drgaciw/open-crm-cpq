-- Rollback: db/rollback/R1_45__trueup_excess_only_policy_and_correction_revisions.sql
-- DRG-1034 (Pricing A4 / F6: T09..T12) & DRG-570 (Attested snapshot pinning, dispute/incomplete window holds,
-- excess-only default vs signed cliff exception, immutable original assessment + linked correction revisions).

CREATE TABLE trueup_a4_assessments (
    id                      UUID            PRIMARY KEY,
    tenant_id               UUID            NOT NULL,
    snapshot_id             UUID            NOT NULL UNIQUE,
    snapshot_digest         VARCHAR(64)     NOT NULL CHECK (snapshot_digest ~ '^[0-9a-f]{64}$'),
    contract_id             UUID            NOT NULL,
    subscription_id         TEXT            NOT NULL CHECK (btrim(subscription_id) <> ''),
    metric_code             TEXT            NOT NULL CHECK (btrim(metric_code) <> ''),
    window_start            TIMESTAMPTZ     NOT NULL,
    window_end              TIMESTAMPTZ     NOT NULL CHECK (window_end > window_start),
    state                   VARCHAR(32)     NOT NULL CHECK (state IN ('FINALIZED', 'CORRECTION_PROPOSED')),
    outcome                 VARCHAR(32)     NOT NULL CHECK (outcome IN ('NO_EXCEEDANCE', 'WITHIN_TOLERANCE', 'TRUE_UP_REQUIRED', 'FROZEN_SKIPPED')),
    pricing_mode            VARCHAR(32)     NOT NULL DEFAULT 'EXCESS_ONLY' CHECK (pricing_mode IN ('EXCESS_ONLY', 'CLIFF')),
    signed_exception_ref    TEXT,
    policy_version          INTEGER         NOT NULL CHECK (policy_version > 0),
    field_sources_json      JSONB           NOT NULL CHECK (jsonb_typeof(field_sources_json) = 'object'),
    aggregation             VARCHAR(32)     NOT NULL CHECK (aggregation IN ('PEAK', 'AVERAGE', 'SUM', 'P95', 'END_OF_PERIOD')),
    rounding_rule           VARCHAR(64)     NOT NULL CHECK (btrim(rounding_rule) <> ''),
    entitlement             NUMERIC(19, 4)  NOT NULL CHECK (entitlement >= 0),
    tolerance_pct           NUMERIC(19, 4)  NOT NULL CHECK (tolerance_pct >= 0),
    tolerance_threshold     NUMERIC(19, 4)  NOT NULL CHECK (tolerance_threshold >= 0),
    peak                    NUMERIC(19, 4)  NOT NULL CHECK (peak >= 0),
    raw_excess              NUMERIC(19, 4)  NOT NULL CHECK (raw_excess >= 0),
    pack_size               NUMERIC(19, 4)  NOT NULL CHECK (pack_size > 0),
    billed_packs            NUMERIC(19, 0)  NOT NULL CHECK (billed_packs >= 0),
    billed_units            NUMERIC(19, 4)  NOT NULL CHECK (billed_units >= 0),
    unit_rate               NUMERIC(19, 4)  NOT NULL CHECK (unit_rate >= 0),
    licence_amount          NUMERIC(19, 2)  NOT NULL CHECK (licence_amount >= 0),
    backdating_amount       NUMERIC(19, 2)  NOT NULL DEFAULT 0.00 CHECK (backdating_amount >= 0),
    carry_forward_shortfall NUMERIC(19, 4)  NOT NULL DEFAULT 0.0000 CHECK (carry_forward_shortfall >= 0),
    amount                  NUMERIC(19, 2)  NOT NULL CHECK (amount >= 0),
    currency                VARCHAR(3)      NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    parent_assessment_id    UUID            REFERENCES trueup_a4_assessments(id),
    correction_approval_ref TEXT,
    delta_amount            NUMERIC(19, 2),
    trace_digest            VARCHAR(64)     NOT NULL CHECK (trace_digest ~ '^[0-9a-f]{64}$'),
    assessed_by             TEXT            NOT NULL CHECK (btrim(assessed_by) <> ''),
    assessed_at             TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CHECK (pricing_mode <> 'CLIFF' OR nullif(btrim(signed_exception_ref), '') IS NOT NULL),
    CHECK ((parent_assessment_id IS NULL AND correction_approval_ref IS NULL AND delta_amount IS NULL)
        OR (parent_assessment_id IS NOT NULL AND nullif(btrim(correction_approval_ref), '') IS NOT NULL AND delta_amount IS NOT NULL))
);

CREATE UNIQUE INDEX uq_trueup_a4_one_finalized_per_window
    ON trueup_a4_assessments (tenant_id, contract_id, subscription_id, metric_code, window_start, window_end)
    WHERE parent_assessment_id IS NULL AND state = 'FINALIZED';

CREATE INDEX idx_trueup_a4_assessments_tenant_parent
    ON trueup_a4_assessments (tenant_id, parent_assessment_id);

CREATE TABLE trueup_a4_review_holds (
    id              UUID        PRIMARY KEY,
    tenant_id       UUID        NOT NULL,
    snapshot_id     UUID        NOT NULL,
    snapshot_digest VARCHAR(64),
    reason_code     VARCHAR(64) NOT NULL CHECK (reason_code IN (
        'UNATTESTED_SNAPSHOT_HOLD',
        'DISPUTED_WINDOW_HOLD',
        'INCOMPLETE_WINDOW_HOLD',
        'SNAPSHOT_DIGEST_MISMATCH_HOLD',
        'UNAUTHORIZED_CORRECTION_HOLD',
        'POLICY_VALIDATION_HOLD'
    )),
    detail          TEXT        NOT NULL CHECK (btrim(detail) <> ''),
    actor           TEXT        NOT NULL CHECK (btrim(actor) <> ''),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_trueup_a4_review_holds_tenant_snapshot
    ON trueup_a4_review_holds (tenant_id, snapshot_id, created_at DESC);

CREATE OR REPLACE FUNCTION reject_trueup_a4_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'trueup_a4_assessments and trueup_a4_review_holds are append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_trueup_a4_assessments_no_update
    BEFORE UPDATE ON trueup_a4_assessments
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_a4_mutation();

CREATE TRIGGER trg_trueup_a4_assessments_no_delete
    BEFORE DELETE ON trueup_a4_assessments
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_a4_mutation();

CREATE TRIGGER trg_trueup_a4_review_holds_no_update
    BEFORE UPDATE ON trueup_a4_review_holds
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_a4_mutation();

CREATE TRIGGER trg_trueup_a4_review_holds_no_delete
    BEFORE DELETE ON trueup_a4_review_holds
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_a4_mutation();
