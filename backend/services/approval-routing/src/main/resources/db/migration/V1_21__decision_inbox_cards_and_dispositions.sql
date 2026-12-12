-- Rollback: db/rollback/V1_21__drop_decision_inbox_cards_and_dispositions.sql
-- DRG-1074 (BC-04-08, Decision N6.1..N6.3):
-- Evidence-based decision inbox cards (strictly separating business rule results from action-ID-only model advice),
-- idempotent revision-checked user dispositions (never creating automatic commercial mutations), and separate
-- dismissal evaluation-quality telemetry.

CREATE TABLE decision_inbox_cards (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    subject_type VARCHAR(64) NOT NULL,
    subject_id VARCHAR(128) NOT NULL,
    subject_revision INTEGER NOT NULL,
    decision_question TEXT NOT NULL,
    business_rule_verdict VARCHAR(64) NOT NULL,
    business_rule_tier VARCHAR(64),
    business_rule_reason_codes_json TEXT NOT NULL,
    model_recommended_action_id VARCHAR(64),
    model_confidence NUMERIC(6, 4),
    model_id VARCHAR(128),
    advisory_evaluation_id VARCHAR(128),
    evidence_citations_json TEXT NOT NULL,
    missing_info_json TEXT NOT NULL,
    alternatives_json TEXT NOT NULL,
    revision_diff_json TEXT NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_decision_inbox_cards_revision CHECK (subject_revision >= 1),
    CONSTRAINT chk_decision_inbox_cards_status CHECK (status IN (
        'OPEN', 'STALE', 'ACTIONED', 'DISMISSED', 'EXPIRED'
    ))
);

CREATE UNIQUE INDEX uq_decision_inbox_cards_subject_revision
    ON decision_inbox_cards (tenant_id, subject_type, subject_id, subject_revision);

CREATE INDEX idx_decision_inbox_cards_tenant_status
    ON decision_inbox_cards (tenant_id, status, expires_at);

CREATE TABLE decision_inbox_dispositions (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    card_id UUID NOT NULL REFERENCES decision_inbox_cards (id),
    subject_revision INTEGER NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    actor_id VARCHAR(128) NOT NULL,
    actor_roles VARCHAR(255) NOT NULL,
    action_type VARCHAR(32) NOT NULL,
    routed_owning_service VARCHAR(128),
    commercial_mutation_created BOOLEAN NOT NULL DEFAULT FALSE,
    comment TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_decision_inbox_dispositions_action CHECK (action_type IN (
        'REQUEST_EVIDENCE', 'ACKNOWLEDGE', 'DISMISS', 'PROPOSE_DRAFT'
    )),
    CONSTRAINT chk_decision_inbox_dispositions_no_mutation CHECK (commercial_mutation_created = FALSE)
);

CREATE UNIQUE INDEX uq_decision_inbox_dispositions_card_idem
    ON decision_inbox_dispositions (tenant_id, card_id, idempotency_key);

CREATE UNIQUE INDEX uq_decision_inbox_dispositions_card_rev_once
    ON decision_inbox_dispositions (tenant_id, card_id, subject_revision);

CREATE TABLE decision_dismissal_quality_telemetry (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    disposition_id UUID NOT NULL REFERENCES decision_inbox_dispositions (id),
    card_id UUID NOT NULL REFERENCES decision_inbox_cards (id),
    advisory_evaluation_id VARCHAR(128),
    dismissal_reason_code VARCHAR(64) NOT NULL,
    reviewer_note TEXT,
    actor_id VARCHAR(128) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_decision_dismissal_telemetry_eval
    ON decision_dismissal_quality_telemetry (tenant_id, advisory_evaluation_id);
