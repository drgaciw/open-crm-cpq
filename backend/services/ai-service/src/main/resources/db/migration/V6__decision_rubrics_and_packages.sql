-- DRG-1069 / DRG-1070 / DRG-1071 (W49.2): tenant-scoped versioned decision rubrics, signed packages,
-- and append-only decision evaluation audit runs in schema ai.

CREATE TABLE ai.decision_rubric_versions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id TEXT NOT NULL,
    rubric_key TEXT NOT NULL,
    version_number INTEGER NOT NULL CHECK (version_number >= 1),
    status TEXT NOT NULL CHECK (status IN ('DRAFT', 'TESTED', 'APPROVED', 'ACTIVE', 'RETIRED')),
    author_id TEXT NOT NULL,
    approver_id TEXT,
    package_digest_sha256 TEXT NOT NULL,
    definition_json JSONB NOT NULL,
    capability_profile_json JSONB NOT NULL,
    parent_shared_hard_rules_hash TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    approved_at TIMESTAMPTZ,
    activated_at TIMESTAMPTZ,
    retired_at TIMESTAMPTZ,
    CONSTRAINT uq_decision_rubric_versions_tenant_key_ver
        UNIQUE (tenant_id, rubric_key, version_number),
    CONSTRAINT chk_decision_rubric_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT chk_decision_rubric_key_not_blank
        CHECK (length(btrim(rubric_key)) > 0),
    CONSTRAINT chk_decision_rubric_author_valid
        CHECK (length(btrim(author_id)) > 0 AND lower(btrim(author_id)) <> 'system'),
    CONSTRAINT chk_decision_rubric_approver_independent
        CHECK (approver_id IS NULL OR (length(btrim(approver_id)) > 0
            AND lower(btrim(approver_id)) <> 'system'
            AND approver_id <> author_id)),
    CONSTRAINT chk_decision_rubric_digest_hex
        CHECK (package_digest_sha256 ~ '^[0-9a-f]{64}$')
);

CREATE UNIQUE INDEX uq_decision_rubric_one_active
    ON ai.decision_rubric_versions (tenant_id, rubric_key)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_decision_rubric_tenant_key
    ON ai.decision_rubric_versions (tenant_id, rubric_key, version_number DESC);

CREATE TABLE ai.decision_evaluation_runs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id TEXT NOT NULL,
    rubric_version_id UUID REFERENCES ai.decision_rubric_versions (id),
    provider TEXT NOT NULL,
    requested_model TEXT NOT NULL,
    observed_model TEXT,
    criteria_order_json JSONB NOT NULL,
    distribution_json JSONB,
    probability_of_yes NUMERIC(10,6),
    provider_confidence NUMERIC(10,6),
    derived_certainty NUMERIC(10,6),
    confidence_semantics TEXT NOT NULL CHECK (confidence_semantics IN ('PROVIDER_REPORTED', 'DERIVED', 'NONE')),
    status TEXT NOT NULL CHECK (status IN ('EVALUATED', 'ABSTAINED', 'INVALID', 'UNAVAILABLE')),
    correlation_id TEXT,
    provider_response_id TEXT,
    cost_units NUMERIC(19,6) NOT NULL DEFAULT 0 CHECK (cost_units >= 0),
    attempt_count INTEGER NOT NULL DEFAULT 1 CHECK (attempt_count >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_decision_eval_tenant_not_blank
        CHECK (length(btrim(tenant_id)) > 0)
);

CREATE INDEX idx_decision_eval_runs_tenant_created
    ON ai.decision_evaluation_runs (tenant_id, created_at DESC);

CREATE OR REPLACE FUNCTION ai.reject_decision_run_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'ai.decision_evaluation_runs is append-only; % is prohibited', TG_OP
        USING ERRCODE = '42501';
END;
$$;

CREATE TRIGGER trg_decision_eval_runs_no_update_delete
    BEFORE UPDATE OR DELETE ON ai.decision_evaluation_runs
    FOR EACH ROW
    EXECUTE FUNCTION ai.reject_decision_run_mutation();

CREATE TRIGGER trg_decision_eval_runs_no_truncate
    BEFORE TRUNCATE ON ai.decision_evaluation_runs
    FOR EACH STATEMENT
    EXECUTE FUNCTION ai.reject_decision_run_mutation();
