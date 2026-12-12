-- Rollback: db/rollback/V1_44_3_1__revert_recorded_commitment_agreements.sql
-- DRG-1060: trusted CAM terms, grants and complete billed statements keyed by evidence reference.
-- Use JSON as in V1_44_3 to retain the decimal representation of individual tiers.
CREATE TABLE commitment_agreements (
    tenant_id UUID NOT NULL,
    agreement_id VARCHAR(255) NOT NULL CHECK (btrim(agreement_id) <> ''),
    agreement_version INTEGER NOT NULL CHECK (agreement_version > 0),
    period_start DATE NOT NULL,
    snapshot JSON NOT NULL,
    PRIMARY KEY (tenant_id, agreement_id, agreement_version, period_start),
    CHECK ((snapshot #>> '{agreement,id}') IS NOT DISTINCT FROM agreement_id),
    CHECK ((snapshot #>> '{agreement,version}')::integer IS NOT DISTINCT FROM agreement_version),
    CHECK (json_typeof(snapshot -> 'newCredits') IS NOT DISTINCT FROM 'array'),
    CHECK (json_typeof(snapshot -> 'billedEvidence') IS NOT DISTINCT FROM 'object')
);
