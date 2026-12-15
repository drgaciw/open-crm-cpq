-- Manual guarded rollback for V1_35__commercial_decision_audit_pricing_rule_outcomes.sql (DRG-612 A3.1..A3.4).
-- Drops triggers, trigger function, indexes, and table in explicit reverse dependency order within a single transaction,
-- then removes version 1.35 from flyway_schema_history.

BEGIN;

SET LOCAL search_path TO quote;

DROP TRIGGER IF EXISTS trg_commercial_decision_pricing_audits_no_delete ON commercial_decision_pricing_audits;
DROP TRIGGER IF EXISTS trg_commercial_decision_pricing_audits_no_update ON commercial_decision_pricing_audits;
DROP FUNCTION IF EXISTS quote.reject_commercial_decision_pricing_audit_mutation();
DROP INDEX IF EXISTS idx_cdpa_exact_reuse_lookup;
DROP INDEX IF EXISTS idx_cdpa_tenant_trace;
DROP INDEX IF EXISTS idx_cdpa_tenant_subject_rev;
DROP TABLE IF EXISTS commercial_decision_pricing_audits;

DELETE FROM flyway_schema_history WHERE version = '1.35';

COMMIT;
