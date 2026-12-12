-- Rollback: db/rollback/V1_20__drop_decision_authority_and_advisory_separation.sql
-- DRG-442..445 (A2.1..A2.3) + DRG-310 (A3.1..A3.4): additive separation of evaluator/advisory IDs
-- from commercial authority/action IDs, distinct advisory vs binding policy/route/disposition fields,
-- release-identity drift quarantine, and canonical evidence digest scoping on decision_records.

ALTER TABLE decision_records
    ADD COLUMN IF NOT EXISTS advisory_evaluation_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS pricing_calculation_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS policy_verdict_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS authorized_action_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS advisory_tier VARCHAR(64),
    ADD COLUMN IF NOT EXISTS advisory_vocabulary VARCHAR(32),
    ADD COLUMN IF NOT EXISTS minimum_policy_tier VARCHAR(64),
    ADD COLUMN IF NOT EXISTS actual_route_tiers VARCHAR(255),
    ADD COLUMN IF NOT EXISTS human_disposition VARCHAR(64),
    ADD COLUMN IF NOT EXISTS capability_profile_version VARCHAR(64),
    ADD COLUMN IF NOT EXISTS requested_model_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS returned_model_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS approved_release_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS observed_release_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS release_quarantined BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS canonical_evidence_digest VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_decision_records_tenant_quote_version
    ON decision_records (tenant_id, quote_id, quote_version);
