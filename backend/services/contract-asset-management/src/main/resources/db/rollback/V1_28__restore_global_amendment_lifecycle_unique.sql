-- Manual rollback of V1_28 (DRG-978). Restores the global unique constraint on lifecycle_change_id.
-- Refuses while two tenants hold the same lifecycle_change_id; rows are never deleted or rewritten here.
-- The lock blocks concurrent writes between the check and the constraint, and the refusal aborts the transaction.
BEGIN;
SET LOCAL search_path TO contract, public;
LOCK TABLE amendment_documents IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM amendment_documents GROUP BY lifecycle_change_id HAVING count(*) > 1) THEN
        RAISE EXCEPTION 'rollback refused: a lifecycle_change_id is used by more than one document';
    END IF;
END
$$;

ALTER TABLE amendment_documents DROP CONSTRAINT IF EXISTS uq_amendment_document_lifecycle;
ALTER TABLE amendment_documents ADD CONSTRAINT uq_amendment_document_lifecycle UNIQUE (lifecycle_change_id);
COMMIT;
