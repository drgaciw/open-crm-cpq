-- DRG-449 / BC-05-03: request pricing and display the waterfall.
-- Additive. One nullable column on quote_line_items:
--   margin_fraction  cost-basis margin pricing-service returned for the line at the last calculate, as a fraction
--                    (0.35 = 35%). NULL when pricing derived none (placeholder margin source, missing cost, zero net)
--                    or the line has not been priced since it was added or edited.
-- No backfill: existing lines get a margin at their next calculate.
-- Rollback (apply in the quote schema):
--   ALTER TABLE quote_line_items DROP COLUMN IF EXISTS margin_fraction;

SET search_path TO quote;

ALTER TABLE quote_line_items
    ADD COLUMN margin_fraction NUMERIC(12, 6);
