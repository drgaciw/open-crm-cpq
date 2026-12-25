-- Rollback: db/rollback/R1_36__lifecycle_continuation_binding.sql
-- Only trusted quote authoring may populate a binding. Existing changes stay unbound.
ALTER TABLE lifecycle_changes
    ADD COLUMN continuation_quote_id bigint UNIQUE REFERENCES quotes(id),
    ADD COLUMN bound_priced_version bigint,
    ADD COLUMN bound_revision integer,
    ADD COLUMN bound_quote_version bigint,
    ADD COLUMN bound_customer_id varchar(255),
    ADD COLUMN bound_commercial_digest varchar(128),
    ADD COLUMN approval_ref varchar(128),
    ADD COLUMN approval_tier varchar(64),
    ADD CONSTRAINT lifecycle_complete_binding CHECK (
        num_nonnulls(continuation_quote_id, bound_priced_version, bound_revision,
                     bound_quote_version, bound_customer_id, bound_commercial_digest) IN (0,6)
        AND btrim(bound_customer_id) <> '' AND btrim(bound_commercial_digest) <> '');
