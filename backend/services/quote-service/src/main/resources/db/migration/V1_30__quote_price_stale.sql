-- DRG-996: general price_stale flag for all quotes (flat and ramp).
-- Manual rollback: backend/services/quote-service/src/main/resources/db/rollback/V1_30__drop_quote_price_stale.sql

SET search_path TO quote;

ALTER TABLE quotes
    ADD COLUMN IF NOT EXISTS price_stale BOOLEAN NOT NULL DEFAULT FALSE;
