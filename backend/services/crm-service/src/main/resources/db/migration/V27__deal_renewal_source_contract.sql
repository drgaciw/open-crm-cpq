-- DRG-462 / BC-07-05 Slice 3: additive nullable renewal source-contract link columns on crm.deals.
-- Additive only: no existing row is modified or backfilled. Existing deals keep NULL in all four columns.

SET search_path TO crm;

ALTER TABLE crm.deals
    ADD COLUMN IF NOT EXISTS source_contract_id VARCHAR(36),
    ADD COLUMN IF NOT EXISTS source_term_end DATE,
    ADD COLUMN IF NOT EXISTS renewal_opportunity_id VARCHAR(36),
    ADD COLUMN IF NOT EXISTS renewal_dedupe_key VARCHAR(200);

CREATE UNIQUE INDEX IF NOT EXISTS uq_deals_renewal_dedupe_active
    ON crm.deals (renewal_dedupe_key)
    WHERE renewal_dedupe_key IS NOT NULL AND is_deleted = FALSE;

CREATE INDEX IF NOT EXISTS idx_deals_source_contract_id
    ON crm.deals (source_contract_id)
    WHERE source_contract_id IS NOT NULL;

COMMENT ON COLUMN crm.deals.source_contract_id IS
    'DRG-462: CAM contract UUID that originated this renewal opportunity (NULL for non-renewal deals).';
COMMENT ON COLUMN crm.deals.source_term_end IS
    'DRG-462: expiring term end date of the source contract.';
COMMENT ON COLUMN crm.deals.renewal_opportunity_id IS
    'DRG-462: CAM renewal_opportunities.id UUID that triggered this CRM renewal deal.';
COMMENT ON COLUMN crm.deals.renewal_dedupe_key IS
    'DRG-462: idempotency key guarding at-most-one active CRM renewal deal per renewal opportunity.';
