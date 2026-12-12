DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM verified_trueup_terms) OR EXISTS (SELECT 1 FROM verified_trueup_ledger) THEN
        RAISE EXCEPTION 'Refusing rollback with verified terms or assessment history';
    END IF;
END;
$$;
ALTER TABLE verified_trueup_terms DROP CONSTRAINT fk_trueup_prior;
DROP TABLE verified_trueup_ledger;
DROP TABLE verified_trueup_terms;
DROP FUNCTION reject_trueup_ledger_change();
