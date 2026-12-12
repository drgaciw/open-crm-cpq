SET search_path TO quote;

-- DRG-312 (BC-20-04, A3.1..A3.3): Revision-bound advisory evidence linked to immutable
-- pricing calculation, policy verdict, approval/authorized action, and release identity metadata.
CREATE TABLE quote_advisory_evidence (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    quote_id UUID NOT NULL,
    quote_version INTEGER NOT NULL CHECK (quote_version >= 1),
    trace_id VARCHAR(128) NOT NULL,
    advisory_evaluation_id VARCHAR(128) NOT NULL,
    pricing_calculation_id VARCHAR(128),
    policy_verdict_id VARCHAR(128),
    authorized_action_id VARCHAR(128),
    rubric_version VARCHAR(64) NOT NULL,
    rubric_digest VARCHAR(128) NOT NULL,
    feature_hash VARCHAR(128) NOT NULL,
    evaluator_version VARCHAR(64) NOT NULL,
    calibration_version VARCHAR(64),
    capability_profile_version VARCHAR(64),
    requested_model_id VARCHAR(128),
    returned_model_id VARCHAR(128),
    approved_release_id VARCHAR(128),
    observed_release_id VARCHAR(128),
    canonical_evidence_digest VARCHAR(128),
    status VARCHAR(32) NOT NULL CHECK (status IN ('CURRENT', 'STALE', 'SUPERSEDED', 'QUARANTINED')),
    payload_json TEXT,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_quote_advisory_evidence_rev_eval
        UNIQUE (tenant_id, quote_id, quote_version, advisory_evaluation_id),
    CONSTRAINT chk_quote_advisory_evidence_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_quote_advisory_evidence_trace_not_blank
        CHECK (length(btrim(trace_id)) > 0),
    CONSTRAINT chk_quote_advisory_evidence_eval_not_blank
        CHECK (length(btrim(advisory_evaluation_id)) > 0)
);

CREATE INDEX idx_quote_advisory_evidence_tenant_quote_ver
    ON quote_advisory_evidence (tenant_id, quote_id, quote_version);
