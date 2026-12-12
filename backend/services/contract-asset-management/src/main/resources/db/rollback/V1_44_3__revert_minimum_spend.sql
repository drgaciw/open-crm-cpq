-- Manual rollback for V1_44_3__minimum_spend.sql.
-- Disable minimum spend first. Roll forward if any settlement or source claim exists.
BEGIN;

-- Keep a concurrent close from writing between the check and the drops.
LOCK TABLE commitment_settlements, commitment_source_claims IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM commitment_settlements)
       OR EXISTS (SELECT 1 FROM commitment_source_claims) THEN
        RAISE EXCEPTION 'Refusing rollback with minimum-spend settlements or source claims';
    END IF;
END;
$$;

DROP TABLE commitment_source_claims;
DROP TABLE commitment_settlements;
DELETE FROM flyway_schema_history WHERE version = '1.44.3';

COMMIT;
