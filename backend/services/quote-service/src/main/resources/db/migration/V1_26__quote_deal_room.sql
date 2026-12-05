-- DRG-453 / BC-05-07: deal room shares (single-use acceptance tokens) and activity timeline.
-- Additive: two new tables, no change to existing ones. Only the SHA-256 of a token is stored.
-- V1_25 and V1_27 belong to DRG-450; this number may need renumbering at merge.
-- Rollback (manual; apply in the quote schema, discards deal room history):
--   DROP TABLE IF EXISTS quote_deal_room_activities;
--   DROP TABLE IF EXISTS quote_deal_room_shares;

SET search_path TO quote;

CREATE TABLE quote_deal_room_shares (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    quote_id BIGINT NOT NULL REFERENCES quotes (id),
    tenant_id VARCHAR(128),
    quote_version BIGINT NOT NULL,
    quote_digest VARCHAR(64) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    consumed_by VARCHAR(255),
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX uq_deal_room_share_token ON quote_deal_room_shares (token_hash);
CREATE INDEX idx_deal_room_share_quote ON quote_deal_room_shares (quote_id);
-- At most one usable token per quote, also under concurrent shares.
CREATE UNIQUE INDEX uq_deal_room_share_open ON quote_deal_room_shares (quote_id)
    WHERE consumed_at IS NULL AND revoked_at IS NULL;

CREATE TABLE quote_deal_room_activities (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    quote_id BIGINT NOT NULL REFERENCES quotes (id),
    share_id BIGINT NOT NULL REFERENCES quote_deal_room_shares (id),
    tenant_id VARCHAR(128),
    activity_type VARCHAR(20) NOT NULL,
    actor VARCHAR(255) NOT NULL,
    comment_text VARCHAR(2000),
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_deal_room_activity_type CHECK (activity_type IN ('SHARED', 'VIEW', 'COMMENT', 'ACCEPTED'))
);

CREATE INDEX idx_deal_room_activity_quote ON quote_deal_room_activities (quote_id, occurred_at DESC, id DESC);
