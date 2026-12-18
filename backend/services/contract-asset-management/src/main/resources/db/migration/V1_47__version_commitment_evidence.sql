-- Rollback: db/rollback/R1_47__drop_commitment_evidence_versions.sql
-- Existing JSON is v1. Keep its original text and decimal scale for replay.
ALTER TABLE commitment_agreements
    ADD COLUMN snapshot_version VARCHAR(16) NOT NULL DEFAULT 'v1',
    ADD CONSTRAINT ck_commitment_agreements_snapshot_version CHECK (snapshot_version = 'v1');

ALTER TABLE commitment_settlements
    ADD COLUMN evidence_version VARCHAR(16) NOT NULL DEFAULT 'v1',
    ADD CONSTRAINT ck_commitment_settlements_evidence_version CHECK (evidence_version = 'v1');
