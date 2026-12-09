-- Manual rollback for V1_39__create_fulfilment_requests.sql (single transaction, no implicit dependent drops).
BEGIN;

DROP INDEX IF EXISTS idx_fulfilment_requests_tenant_document;
DROP TABLE IF EXISTS fulfilment_requests;
DELETE FROM flyway_schema_history WHERE version = '1.39';

COMMIT;
