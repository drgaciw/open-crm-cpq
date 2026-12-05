-- DRG-448 / BC-05-02: add, remove and group quote lines from configurations.
-- Additive. Three nullable columns on quote_line_items:
--   line_number         stable number of the line on its quote; assigned once, never reused or renumbered
--   configuration_hash  lowercase-hex SHA-256 of the frozen configuration the line references (DRG-428)
--   group_name          GroupLines label
-- line_number stays nullable so a binary that predates this migration can still insert lines during rollout;
-- the new binary always assigns it.
-- Backfill: per quote, active lines first in displayed order (sort_order, id), then removed lines, so the
-- visible numbering of an existing quote is 1..n and a removed line's number is never handed out again.
-- Rollback (apply in the quote schema):
--   DROP INDEX IF EXISTS uq_quote_line_items_quote_line_number;
--   ALTER TABLE quote_line_items DROP COLUMN IF EXISTS group_name, DROP COLUMN IF EXISTS configuration_hash, DROP COLUMN IF EXISTS line_number;

SET search_path TO quote;

ALTER TABLE quote_line_items
    ADD COLUMN line_number INTEGER,
    ADD COLUMN configuration_hash VARCHAR(64),
    ADD COLUMN group_name VARCHAR(100);

UPDATE quote_line_items AS line
SET line_number = numbered.line_number
FROM (
    SELECT id,
           ROW_NUMBER() OVER (PARTITION BY quote_id ORDER BY is_deleted, sort_order, id) AS line_number
    FROM quote_line_items
) AS numbered
WHERE line.id = numbered.id;

ALTER TABLE quote_line_items
    ADD CONSTRAINT ck_quote_line_items_line_number_positive CHECK (line_number IS NULL OR line_number > 0),
    ADD CONSTRAINT ck_quote_line_items_configuration_hash CHECK (
        configuration_hash IS NULL OR configuration_hash ~ '^[0-9a-f]{64}$');

CREATE UNIQUE INDEX uq_quote_line_items_quote_line_number
    ON quote_line_items (quote_id, line_number)
    WHERE line_number IS NOT NULL;
