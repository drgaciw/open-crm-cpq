-- Manual rollback for V1_44_3_1__recorded_commitment_agreements.sql.
-- Disable minimum spend first. Roll forward if CAM has recorded any agreements.
BEGIN;

LOCK TABLE commitment_agreements IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM commitment_agreements) THEN
        RAISE EXCEPTION 'Refusing rollback with recorded minimum-spend agreements';
    END IF;
END;
$$;

DROP TABLE commitment_agreements;
DELETE FROM flyway_schema_history WHERE version = '1.44.3.1';

COMMIT;
