-- DRG-521 (BC-12-07) & DRG-522 (BC-12-08) / ADR-030:
-- Per-user encrypted mailbox & calendar OAuth connections, incremental sync state,
-- metadata-only default activity visibility, and contact auto-capture suggestions.

CREATE TABLE mailbox_connections (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    user_id VARCHAR(128) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    mailbox_email VARCHAR(255) NOT NULL,
    oauth_scopes VARCHAR(512) NOT NULL,
    encrypted_access_token TEXT,
    encrypted_refresh_token TEXT,
    token_expires_at TIMESTAMPTZ,
    sync_cursor VARCHAR(512),
    retry_after TIMESTAMPTZ,
    last_error TEXT,
    last_synced_at TIMESTAMPTZ,
    auto_create BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL DEFAULT 'CONNECTED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_mailbox_connections_owner UNIQUE (tenant_id, user_id, provider, mailbox_email),
    CONSTRAINT ck_mailbox_connections_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_mailbox_connections_user CHECK (length(btrim(user_id)) > 0),
    CONSTRAINT ck_mailbox_connections_email CHECK (length(btrim(mailbox_email)) > 0),
    CONSTRAINT ck_mailbox_connections_provider CHECK (provider IN ('GOOGLE', 'MICROSOFT')),
    CONSTRAINT ck_mailbox_connections_status CHECK (status IN ('CONNECTED', 'THROTTLED', 'ERROR', 'DISCONNECTED'))
);

CREATE INDEX idx_mailbox_connections_tenant_user
    ON mailbox_connections (tenant_id, user_id, status);

ALTER TABLE activities
    ADD COLUMN IF NOT EXISTS owner_user_id VARCHAR(128),
    ADD COLUMN IF NOT EXISTS body_shared BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS mailbox_connection_id BIGINT REFERENCES mailbox_connections (id);

CREATE INDEX IF NOT EXISTS idx_activities_mailbox_connection
    ON activities (mailbox_connection_id)
    WHERE mailbox_connection_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_activities_mailbox_email_thread
    ON activities (mailbox_connection_id, email_thread_ref)
    WHERE mailbox_connection_id IS NOT NULL AND email_thread_ref IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_activities_mailbox_calendar_event
    ON activities (mailbox_connection_id, calendar_event_ref)
    WHERE mailbox_connection_id IS NOT NULL AND calendar_event_ref IS NOT NULL;

CREATE TABLE contact_capture_suggestions (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    mailbox_connection_id BIGINT NOT NULL REFERENCES mailbox_connections (id),
    email VARCHAR(255) NOT NULL,
    display_name VARCHAR(255),
    inferred_domain VARCHAR(255),
    inferred_organization_id BIGINT REFERENCES organizations (id),
    source_type VARCHAR(16) NOT NULL,
    source_ref VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_contact_id BIGINT REFERENCES contacts (id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    decided_at TIMESTAMPTZ,
    decided_by VARCHAR(128),
    CONSTRAINT uq_contact_capture_suggestions_conn_email UNIQUE (tenant_id, mailbox_connection_id, email),
    CONSTRAINT ck_contact_capture_suggestions_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_contact_capture_suggestions_email CHECK (length(btrim(email)) > 0),
    CONSTRAINT ck_contact_capture_suggestions_source_type CHECK (source_type IN ('EMAIL', 'MEETING')),
    CONSTRAINT ck_contact_capture_suggestions_status CHECK (status IN ('PENDING', 'APPROVED', 'DISMISSED'))
);

CREATE INDEX idx_contact_capture_suggestions_conn_status
    ON contact_capture_suggestions (tenant_id, mailbox_connection_id, status, created_at DESC);

COMMENT ON TABLE mailbox_connections IS
    'DRG-521 / ADR-030 D-03/D-04: Per-user Google/Microsoft mailbox OAuth connection with AES-256-GCM encrypted tokens and incremental sync state.';
COMMENT ON TABLE contact_capture_suggestions IS
    'DRG-522 / ADR-030: Review queue for unknown business participants when mailbox auto_create is disabled (default).';
