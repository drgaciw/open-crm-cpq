-- Manual rollback for V1_47__version_commitment_evidence.sql.
BEGIN;

LOCK TABLE commitment_agreements, commitment_settlements IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM commitment_agreements WHERE snapshot_version IS DISTINCT FROM 'v1')
       OR EXISTS (SELECT 1 FROM commitment_settlements WHERE evidence_version IS DISTINCT FROM 'v1') THEN
        RAISE EXCEPTION 'Refusing rollback with unsupported commitment evidence versions';
    END IF;
END;
$$;

ALTER TABLE commitment_settlements
    DROP CONSTRAINT ck_commitment_settlements_evidence_version,
    DROP COLUMN evidence_version;

ALTER TABLE commitment_agreements
    DROP CONSTRAINT ck_commitment_agreements_snapshot_version,
    DROP COLUMN snapshot_version;

DELETE FROM flyway_schema_history
WHERE version = '1.47' AND script = 'V1_47__version_commitment_evidence.sql';

COMMIT;
