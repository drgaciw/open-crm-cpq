-- DRG-419 / BC-01-02: money attribute type, multi-level CategoryTree, AssignAttribute and product placement.
--
-- The flat products.category enum is unchanged; the tree is a separate, tenant-scoped taxonomy. tenant_id is the
-- caller's Entra tid (the DRG-418 interim on products.tenant_id), null for service tokens and dev mode.
-- A node's parent is set when it is created and never changed, so the tree cannot form a cycle.
--
-- Rollback is manual (Flyway Community runs no undo scripts), after removing code that reads these, in the
-- product schema:
--   DROP TABLE product_category_assignments;
--   DROP TABLE category_node_attributes;
--   DROP TABLE product_category_nodes;
--   -- only when no MONEY definition is left:
--   ALTER TABLE product_attributes DROP CONSTRAINT chk_product_attributes_data_type;
--   ALTER TABLE product_attributes ADD CONSTRAINT chk_product_attributes_data_type
--       CHECK (data_type IN ('STRING', 'NUMBER', 'BOOLEAN', 'DATE', 'ENUM'));

SET search_path TO product;

ALTER TABLE product_attributes DROP CONSTRAINT chk_product_attributes_data_type;
ALTER TABLE product_attributes ADD CONSTRAINT chk_product_attributes_data_type CHECK (data_type IN (
    'STRING', 'NUMBER', 'BOOLEAN', 'DATE', 'ENUM', 'MONEY'
));

CREATE TABLE product_category_nodes (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    tenant_id VARCHAR(128),
    parent_id BIGINT REFERENCES product_category_nodes(id),
    name VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX uq_category_node_sibling ON product_category_nodes(tenant_id, parent_id, name)
    NULLS NOT DISTINCT WHERE NOT is_deleted;

CREATE TABLE category_node_attributes (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    category_node_id BIGINT NOT NULL REFERENCES product_category_nodes(id),
    attribute_id BIGINT NOT NULL REFERENCES product_attributes(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX uq_category_node_attribute ON category_node_attributes(category_node_id, attribute_id)
    WHERE NOT is_deleted;

CREATE TABLE product_category_assignments (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    category_node_id BIGINT NOT NULL REFERENCES product_category_nodes(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX uq_product_category_assignment ON product_category_assignments(product_id)
    WHERE NOT is_deleted;
CREATE INDEX idx_product_category_assignment_node ON product_category_assignments(category_node_id)
    WHERE NOT is_deleted;
