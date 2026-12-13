SET search_path TO quote;

-- DRG-612 (Decision A3.1..A3.4): Append-only commercial-decision audit joining pricing-rule outcomes
-- & applied continuation/quote lines to calculation, governance verdict, authorization, and capability
-- release identity by immutable IDs.

CREATE TABLE commercial_decision_pricing_audits (
    id                          UUID            PRIMARY KEY,
    tenant_id                   VARCHAR(64)     NOT NULL,
    authorized_scope            VARCHAR(128)    NOT NULL,
    subject_type                VARCHAR(32)     NOT NULL,
    subject_id                  VARCHAR(128)    NOT NULL,
    business_revision           INTEGER         NOT NULL CHECK (business_revision >= 1),
    intent                      VARCHAR(64)     NOT NULL,
    effective_time              TIMESTAMPTZ     NOT NULL,
    correlation_trace_id        VARCHAR(128)    NOT NULL,
    feature_hash                VARCHAR(128)    NOT NULL,
    rubric_version              VARCHAR(64)     NOT NULL,
    rubric_digest               VARCHAR(128)    NOT NULL,
    evaluator_id                VARCHAR(128)    NOT NULL,
    calibration_version         VARCHAR(64)     NOT NULL,
    evaluation_id               VARCHAR(128)    NOT NULL,
    advisory_evaluation_id      VARCHAR(128),
    pricing_calculation_id      VARCHAR(128),
    policy_id                   VARCHAR(128),
    policy_version              VARCHAR(64),
    pricing_mode                VARCHAR(64),
    rules_fired_json            JSONB           NOT NULL DEFAULT '[]'::jsonb,
    waterfall_trace_digest      VARCHAR(128),
    inputs_snapshot_digest      VARCHAR(128),
    governance_verdict_id       VARCHAR(128),
    authorization_id            VARCHAR(128),
    applied_line_id             VARCHAR(128),
    capability_profile_version  VARCHAR(64)     NOT NULL,
    transport                   VARCHAR(64)     NOT NULL,
    account_tier                VARCHAR(64)     NOT NULL,
    requested_model_id          VARCHAR(128)    NOT NULL,
    returned_model_id           VARCHAR(128),
    approved_release_id         VARCHAR(128),
    observed_release_id         VARCHAR(128),
    release_identity_observed   BOOLEAN         NOT NULL DEFAULT FALSE,
    canonical_evidence_digest   VARCHAR(128)    NOT NULL,
    media_evidence_json         JSONB,
    status                      VARCHAR(32)     NOT NULL CHECK (status IN ('ACTIVE', 'SUPERSEDED', 'QUARANTINED_RELEASE_DRIFT')),
    requalification_required    BOOLEAN         NOT NULL DEFAULT FALSE,
    quarantine_reason           TEXT,
    recorded_by                 VARCHAR(128)    NOT NULL,
    recorded_at                 TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_commercial_decision_pricing_audit_dedupe
        UNIQUE (tenant_id, subject_id, business_revision, evaluation_id),
    CONSTRAINT chk_cdpa_tenant_not_blank CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_cdpa_subject_not_blank CHECK (length(btrim(subject_id)) > 0),
    CONSTRAINT chk_cdpa_trace_not_blank CHECK (length(btrim(correlation_trace_id)) > 0),
    CONSTRAINT chk_cdpa_eval_not_blank CHECK (length(btrim(evaluation_id)) > 0),
    CONSTRAINT chk_cdpa_observed_release_consistency
        CHECK (NOT release_identity_observed OR nullif(btrim(observed_release_id), '') IS NOT NULL)
);

CREATE INDEX idx_cdpa_tenant_subject_rev
    ON commercial_decision_pricing_audits (tenant_id, subject_id, business_revision DESC);

CREATE INDEX idx_cdpa_tenant_trace
    ON commercial_decision_pricing_audits (tenant_id, correlation_trace_id);

CREATE INDEX idx_cdpa_exact_reuse_lookup
    ON commercial_decision_pricing_audits (
        tenant_id, authorized_scope, subject_id, business_revision,
        feature_hash, rubric_digest, evaluator_id, calibration_version
    );

CREATE OR REPLACE FUNCTION quote.reject_commercial_decision_pricing_audit_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'quote.commercial_decision_pricing_audits is append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_commercial_decision_pricing_audits_no_update
    BEFORE UPDATE ON commercial_decision_pricing_audits
    FOR EACH ROW EXECUTE FUNCTION quote.reject_commercial_decision_pricing_audit_mutation();

CREATE TRIGGER trg_commercial_decision_pricing_audits_no_delete
    BEFORE DELETE ON commercial_decision_pricing_audits
    FOR EACH ROW EXECUTE FUNCTION quote.reject_commercial_decision_pricing_audit_mutation();
