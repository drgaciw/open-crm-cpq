-- DATA-DESTRUCTIVE: drops the DRG-462 renewal source-contract link columns and indexes on crm.deals,
-- removing any recorded source_contract_id, source_term_end, renewal_opportunity_id, and renewal_dedupe_key values.
-- Manual rollback of V27__deal_renewal_source_contract.sql. Not a Flyway migration (db/rollback is outside
-- classpath:db/migration). Does not drop or modify any object from V1 through V26.

BEGIN;

SET search_path TO crm;

DROP INDEX IF EXISTS crm.uq_deals_renewal_dedupe_active;
DROP INDEX IF EXISTS crm.idx_deals_source_contract_id;

ALTER TABLE crm.deals
    DROP COLUMN IF EXISTS renewal_dedupe_key,
    DROP COLUMN IF EXISTS renewal_opportunity_id,
    DROP COLUMN IF EXISTS source_term_end,
    DROP COLUMN IF EXISTS source_contract_id;

DELETE FROM crm.flyway_schema_history WHERE version = '27';

COMMIT;
