-- DRG-901 / ADR-031 D-06. Saved list views in the crm schema, JDBC-mapped by SavedViewStore.
-- One row per (tenant, entity, owner, name). visibility is private (owner only) or tenant (shared).
-- filter_spec and column_keys hold validated view configuration as JSON text. They are never
-- queried by value, so this is not the JSON-per-record value store ADR-031 D-01 rejects.
-- No foreign key to field_definition: views name fields by stable key (D-03), and the service
-- rejects unknown keys when a view is written.

CREATE TABLE saved_view (
    id BIGSERIAL PRIMARY KEY,
    tenant VARCHAR(128) NOT NULL,
    entity VARCHAR(32) NOT NULL,
    owner VARCHAR(255) NOT NULL,
    name VARCHAR(120) NOT NULL,
    visibility VARCHAR(16) NOT NULL,
    filter_spec TEXT NOT NULL DEFAULT '[]',
    sort_key VARCHAR(64),
    sort_direction VARCHAR(4),
    column_keys TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_saved_view_entity CHECK (entity IN ('organization', 'contact', 'deal')),
    CONSTRAINT ck_saved_view_visibility CHECK (visibility IN ('private', 'tenant')),
    CONSTRAINT ck_saved_view_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_saved_view_sort CHECK (
        (sort_key IS NULL AND sort_direction IS NULL)
        OR (sort_key IS NOT NULL AND sort_direction IN ('asc', 'desc'))),
    CONSTRAINT uq_saved_view_owner_name UNIQUE (tenant, entity, owner, name)
);

CREATE INDEX idx_saved_view_tenant_entity_visibility ON saved_view (tenant, entity, visibility);
