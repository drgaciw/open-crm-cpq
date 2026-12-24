BEGIN;
SET LOCAL search_path TO quote;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM lifecycle_changes WHERE continuation_quote_id IS NOT NULL
               OR approval_ref IS NOT NULL OR approval_tier IS NOT NULL) THEN
        RAISE EXCEPTION 'Refusing to discard lifecycle approval evidence';
    END IF;
END;
$$;
ALTER TABLE lifecycle_changes DROP CONSTRAINT lifecycle_complete_binding,
    DROP COLUMN continuation_quote_id, DROP COLUMN bound_priced_version, DROP COLUMN bound_revision,
    DROP COLUMN bound_quote_version, DROP COLUMN bound_customer_id, DROP COLUMN bound_commercial_digest,
    DROP COLUMN approval_ref, DROP COLUMN approval_tier;
DELETE FROM flyway_schema_history WHERE version = '1.36';
COMMIT;
