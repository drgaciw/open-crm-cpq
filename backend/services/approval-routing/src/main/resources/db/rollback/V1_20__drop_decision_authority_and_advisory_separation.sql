-- Manual guarded rollback for V1_20__decision_authority_and_advisory_separation.sql (DRG-442..445, DRG-310).
-- Single-transaction, explicit-drop rollback without cascading drops.

BEGIN;

DROP INDEX IF EXISTS idx_decision_records_tenant_quote_version;

ALTER TABLE decision_records
    DROP COLUMN IF EXISTS canonical_evidence_digest,
    DROP COLUMN IF EXISTS release_quarantined,
    DROP COLUMN IF EXISTS observed_release_id,
    DROP COLUMN IF EXISTS approved_release_id,
    DROP COLUMN IF EXISTS returned_model_id,
    DROP COLUMN IF EXISTS requested_model_id,
    DROP COLUMN IF EXISTS capability_profile_version,
    DROP COLUMN IF EXISTS human_disposition,
    DROP COLUMN IF EXISTS actual_route_tiers,
    DROP COLUMN IF EXISTS minimum_policy_tier,
    DROP COLUMN IF EXISTS advisory_vocabulary,
    DROP COLUMN IF EXISTS advisory_tier,
    DROP COLUMN IF EXISTS authorized_action_id,
    DROP COLUMN IF EXISTS policy_verdict_id,
    DROP COLUMN IF EXISTS pricing_calculation_id,
    DROP COLUMN IF EXISTS advisory_evaluation_id;

DELETE FROM flyway_schema_history WHERE version = '1.20';

COMMIT;
