-- DRG-716 (D-716-3). A saved quote term extension is a P04 commercial decision (CPQ Decision 2026-11-01).
-- It is recorded in commercial_decision_audit (V1_11) at the quote-level grain. A standalone quote has no
-- subscription, so subscription_id becomes nullable. Rows are never given a fabricated subscription value.
-- Additive only: no other column, index or table changes. Existing renewal draft rows keep their values.
--
-- Rollback is manual. Flyway Community does not run undo scripts. Apply in the quote schema. It refuses
-- while any row has a NULL subscription_id; it never fills values in. Stop the writers (quote-service) or
-- remove those rows deliberately first, by an owner-approved data decision.
--   DO $$
--   BEGIN
--       IF EXISTS (SELECT 1 FROM commercial_decision_audit WHERE subscription_id IS NULL) THEN
--           RAISE EXCEPTION 'V1_22 rollback refused: commercial_decision_audit has rows with NULL subscription_id';
--       END IF;
--       ALTER TABLE commercial_decision_audit ALTER COLUMN subscription_id SET NOT NULL;
--   END $$;

ALTER TABLE commercial_decision_audit ALTER COLUMN subscription_id DROP NOT NULL;
