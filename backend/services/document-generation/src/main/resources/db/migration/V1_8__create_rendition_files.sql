-- DRG-456 / BC-06-03: immutable PDF/DOCX renderings of a rendition, one per quote version, locale and format.
-- Migration review required from @drgamtd0 (CODEOWNERS).
CREATE TABLE rendition_files (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(100) NOT NULL,
    rendition_id BIGINT NOT NULL,
    quote_id VARCHAR(255) NOT NULL,
    quote_version INTEGER NOT NULL CHECK (quote_version > 0),
    locale VARCHAR(20) NOT NULL,
    format VARCHAR(10) NOT NULL CHECK (format IN ('PDF', 'DOCX')),
    snapshot_source VARCHAR(30) NOT NULL,
    snapshot_json TEXT NOT NULL,
    snapshot_sha256 VARCHAR(64) NOT NULL,
    content BYTEA NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    size_bytes BIGINT NOT NULL,
    rendered_by VARCHAR(255) NOT NULL,
    rendered_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE (rendition_id, quote_version, locale, format),
    FOREIGN KEY (tenant_id, rendition_id) REFERENCES document_renditions(tenant_id, id),
    CHECK (size_bytes = octet_length(content))
);
CREATE INDEX idx_rendition_files_tenant ON rendition_files(tenant_id, rendition_id);

CREATE FUNCTION reject_rendition_file_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'rendition_files rows are immutable';
END;
$$;

CREATE TRIGGER rendition_files_immutable
    BEFORE UPDATE OR DELETE ON rendition_files
    FOR EACH ROW EXECUTE FUNCTION reject_rendition_file_change();
