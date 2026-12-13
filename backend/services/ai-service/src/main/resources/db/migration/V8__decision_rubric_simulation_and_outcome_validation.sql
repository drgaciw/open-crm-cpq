-- DRG-1072 (Decision N4: Rubric Simulation) & DRG-1073 (Decision N5: Business Outcome Validation)
-- Schema: ai (append-only simulation runs, strictly separated outcome observations, immutable guardrail audit events)

CREATE TABLE IF NOT EXISTS ai.decision_rubric_simulations (
    id                          UUID            PRIMARY KEY,
    tenant_id                   VARCHAR(128)    NOT NULL,
    rubric_key                  VARCHAR(128)    NOT NULL,
    active_rubric_version_id    UUID            REFERENCES ai.decision_rubric_versions(id),
    candidate_rubric_version_id UUID            REFERENCES ai.decision_rubric_versions(id),
    execution_mode              VARCHAR(32)     NOT NULL CHECK (execution_mode IN ('OFFLINE_RECORDED_REPLAY')),
    actor_id                    VARCHAR(128)    NOT NULL,
    promotion_blocked           BOOLEAN         NOT NULL DEFAULT FALSE,
    block_reason                VARCHAR(128),
    total_cases                 INT             NOT NULL CHECK (total_cases >= 0),
    compared_cases              INT             NOT NULL CHECK (compared_cases >= 0),
    changed_recommendations     INT             NOT NULL CHECK (changed_recommendations >= 0),
    rank_reversals              INT             NOT NULL CHECK (rank_reversals >= 0),
    authority_violations        INT             NOT NULL CHECK (authority_violations >= 0),
    incomplete_replay_count     INT             NOT NULL DEFAULT 0 CHECK (incomplete_replay_count >= 0),
    live_reevaluation_count     INT             NOT NULL DEFAULT 0 CHECK (live_reevaluation_count >= 0),
    excluded_case_count         INT             NOT NULL DEFAULT 0 CHECK (excluded_case_count >= 0),
    excluded_fact_count         INT             NOT NULL DEFAULT 0 CHECK (excluded_fact_count >= 0),
    current_total_cost_units    NUMERIC(14, 6)  NOT NULL DEFAULT 0,
    candidate_total_cost_units  NUMERIC(14, 6)  NOT NULL DEFAULT 0,
    current_total_latency_ms    BIGINT          NOT NULL DEFAULT 0,
    candidate_total_latency_ms  BIGINT          NOT NULL DEFAULT 0,
    summary_json                JSONB           NOT NULL,
    created_at                  TIMESTAMPTZ     NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_decision_rubric_simulations_tenant_key_created
    ON ai.decision_rubric_simulations (tenant_id, rubric_key, created_at DESC);

CREATE OR REPLACE FUNCTION ai.reject_decision_simulation_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ai.decision_rubric_simulations is append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_decision_rubric_simulations_no_update
    BEFORE UPDATE ON ai.decision_rubric_simulations
    FOR EACH ROW EXECUTE FUNCTION ai.reject_decision_simulation_mutation();

CREATE TRIGGER trg_decision_rubric_simulations_no_delete
    BEFORE DELETE ON ai.decision_rubric_simulations
    FOR EACH ROW EXECUTE FUNCTION ai.reject_decision_simulation_mutation();

CREATE TABLE IF NOT EXISTS ai.decision_outcome_observations (
    id                      UUID            PRIMARY KEY,
    tenant_id               VARCHAR(128)    NOT NULL,
    case_id                 VARCHAR(128)    NOT NULL,
    use_case                VARCHAR(64)     NOT NULL,
    route_key               VARCHAR(128)    NOT NULL,
    rubric_version          VARCHAR(64)     NOT NULL,
    question_id             VARCHAR(128)    NOT NULL,
    modality                VARCHAR(32)     NOT NULL CHECK (modality IN ('TEXT_ONLY', 'STRUCTURED_ONLY', 'TEXT_AND_DOCUMENT', 'MULTIMODAL_MEDIA')),
    provider                VARCHAR(32)     NOT NULL CHECK (provider IN ('DETERMINISTIC_RULE', 'JEV', 'GEMINI')),
    segment                 VARCHAR(64)     NOT NULL,
    model_advice_json       JSONB           NOT NULL,
    advised_positive        BOOLEAN         NOT NULL,
    advised_probability     NUMERIC(8, 6),
    abstained               BOOLEAN         NOT NULL DEFAULT FALSE,
    reviewer_disposition    VARCHAR(32)     NOT NULL CHECK (reviewer_disposition IN ('ACCEPTED', 'DISMISSED', 'OVERRIDDEN', 'PENDING', 'NOT_REVIEWED')),
    binding_decision        VARCHAR(64)     NOT NULL,
    business_outcome        VARCHAR(32)     NOT NULL CHECK (business_outcome IN ('WON', 'LOST', 'QUALIFIED', 'DISQUALIFIED', 'CONVERTED', 'CHURNED', 'PENDING')),
    advised_at              TIMESTAMPTZ     NOT NULL,
    observation_window_days INT             NOT NULL CHECK (observation_window_days > 0),
    matured_at              TIMESTAMPTZ,
    cost_units              NUMERIC(14, 6)  NOT NULL DEFAULT 0,
    latency_ms              BIGINT          NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ     NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_decision_outcome_observations_tenant_usecase_provider
    ON ai.decision_outcome_observations (tenant_id, use_case, provider, segment);

CREATE INDEX IF NOT EXISTS idx_decision_outcome_observations_tenant_case
    ON ai.decision_outcome_observations (tenant_id, case_id);

CREATE TABLE IF NOT EXISTS ai.decision_profile_guardrail_events (
    id                      UUID            PRIMARY KEY,
    tenant_id               VARCHAR(128)    NOT NULL,
    profile_key             VARCHAR(128)    NOT NULL,
    candidate_version       VARCHAR(64)     NOT NULL,
    prior_policy_reference  VARCHAR(128)    NOT NULL,
    action                  VARCHAR(32)     NOT NULL CHECK (action IN ('RETAIN_BASELINE', 'EXPANSION_BLOCKED', 'REVERTED', 'PROMOTED')),
    breached_segment        VARCHAR(64),
    segment_sample_size     INT             NOT NULL CHECK (segment_sample_size >= 0),
    responsible_reviewer    VARCHAR(128)    NOT NULL,
    reason_code             VARCHAR(128)    NOT NULL,
    evidence_json           JSONB           NOT NULL,
    created_at              TIMESTAMPTZ     NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_decision_profile_guardrail_events_tenant_profile_created
    ON ai.decision_profile_guardrail_events (tenant_id, profile_key, created_at DESC);

CREATE OR REPLACE FUNCTION ai.reject_decision_guardrail_event_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'ai.decision_profile_guardrail_events is append-only; UPDATE and DELETE are forbidden'
        USING ERRCODE = '42501';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_decision_profile_guardrail_events_no_update
    BEFORE UPDATE ON ai.decision_profile_guardrail_events
    FOR EACH ROW EXECUTE FUNCTION ai.reject_decision_guardrail_event_mutation();

CREATE TRIGGER trg_decision_profile_guardrail_events_no_delete
    BEFORE DELETE ON ai.decision_profile_guardrail_events
    FOR EACH ROW EXECUTE FUNCTION ai.reject_decision_guardrail_event_mutation();
