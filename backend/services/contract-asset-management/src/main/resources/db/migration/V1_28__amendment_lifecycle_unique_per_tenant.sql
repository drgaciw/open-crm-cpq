-- DRG-978. The amendment document identity for a lifecycle change is unique within a tenant, not globally.
-- The old constraint (lifecycle_change_id) is replaced by the strictly weaker (tenant_id, lifecycle_change_id).
--
-- Existing-data check: every existing row already satisfies UNIQUE (lifecycle_change_id), so no existing row can
-- violate UNIQUE (tenant_id, lifecycle_change_id); tenant_id is NOT NULL, so no NULL-tenant rows exist. The guard
-- below re-checks this and aborts the migration before any change if it ever does not hold.
-- No data is backfilled or rewritten.
--
-- ROLLBACK (not executed by Flyway): db/rollback/V1_28__restore_global_amendment_lifecycle_unique.sql
-- It refuses while two tenants hold the same lifecycle_change_id.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM amendment_documents GROUP BY tenant_id, lifecycle_change_id HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'V1_28 refused: duplicate (tenant_id, lifecycle_change_id) rows exist';
    END IF;
END
$$;

ALTER TABLE amendment_documents DROP CONSTRAINT uq_amendment_document_lifecycle;
ALTER TABLE amendment_documents
    ADD CONSTRAINT uq_amendment_document_lifecycle UNIQUE (tenant_id, lifecycle_change_id);
