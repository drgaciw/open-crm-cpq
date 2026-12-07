-- DRG-450 / BC-05-04: quote versioning and revision.
-- Additive. One new append-only table: each row is a frozen version of a quote, written by ReviseQuote. The live
-- quote is the working version, numbered one above the highest row. No backfill: an existing quote is on version 1.
-- Prior versions are read-only, so UPDATE and DELETE are refused here as well as in the application.
-- Rollback (apply in the quote schema; drops the version history):
--   DROP TABLE IF EXISTS quote_versions;
--   DROP FUNCTION IF EXISTS refuse_quote_version_change();

SET search_path TO quote;

CREATE TABLE quote_versions (
    id              BIGSERIAL PRIMARY KEY,
    uuid            VARCHAR(36)  NOT NULL UNIQUE,
    quote_id        BIGINT       NOT NULL REFERENCES quotes (id),
    tenant_id       VARCHAR(128),
    version_number  INTEGER      NOT NULL,
    quote_status    VARCHAR(30)  NOT NULL,
    revision_reason VARCHAR(1000),
    snapshot_json   TEXT         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMPTZ,
    created_by      VARCHAR(255),
    updated_by      VARCHAR(255),
    version         BIGINT       DEFAULT 0,
    is_deleted      BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_quote_versions_quote_number UNIQUE (quote_id, version_number),
    CONSTRAINT ck_quote_versions_number_positive CHECK (version_number > 0)
);

CREATE FUNCTION refuse_quote_version_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'quote_versions is append-only: % refused', TG_OP;
END;
$$;

CREATE TRIGGER trg_quote_versions_read_only
    BEFORE UPDATE OR DELETE ON quote_versions
    FOR EACH ROW EXECUTE FUNCTION refuse_quote_version_change();
