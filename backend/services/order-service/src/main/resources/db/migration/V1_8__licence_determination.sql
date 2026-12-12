-- =====================================================
-- Flyway Migration V1_8: Export Licence Determination (DRG-495 / BC-15-03 / ADR-027 D-06)
-- =====================================================
-- Creates tenant-scoped deterministic export licence rules and per-order licence determinations
-- supporting ADR-027 D-06 EXPORT_LICENCE saga holds without retry burn or compensation.
--
-- Rollback: db/rollback/V1_8__drop_licence_determination.sql (manual, explicit-order).
-- =====================================================

CREATE TABLE IF NOT EXISTS orders.licence_rules (
    id                  UUID         PRIMARY KEY,
    tenant_id           VARCHAR(128) NOT NULL,
    rule_code           VARCHAR(64)  NOT NULL,
    eccn_pattern        VARCHAR(128),
    classification_code VARCHAR(64),
    destination_country VARCHAR(8),
    end_use             VARCHAR(64),
    licence_type        VARCHAR(64)  NOT NULL,
    authority           VARCHAR(64)  NOT NULL,
    explanation         TEXT         NOT NULL,
    priority            INTEGER      NOT NULL DEFAULT 100,
    active              BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_licence_rules_tenant_code UNIQUE (tenant_id, rule_code),
    CONSTRAINT ck_licence_rules_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_licence_rules_rule_code CHECK (length(btrim(rule_code)) > 0),
    CONSTRAINT ck_licence_rules_licence_type CHECK (length(btrim(licence_type)) > 0),
    CONSTRAINT ck_licence_rules_authority CHECK (length(btrim(authority)) > 0),
    CONSTRAINT ck_licence_rules_explanation CHECK (length(btrim(explanation)) > 0),
    CONSTRAINT ck_licence_rules_priority CHECK (priority >= 0)
);

CREATE INDEX IF NOT EXISTS idx_licence_rules_tenant_active
    ON orders.licence_rules (tenant_id, active, priority ASC, rule_code ASC);

COMMENT ON TABLE orders.licence_rules IS
    'DRG-495 / BC-15-03: Tenant-scoped deterministic export licence determination rules (ECCN, classification, destination, end-use).';

CREATE TABLE IF NOT EXISTS orders.order_licence_determinations (
    id                  UUID         PRIMARY KEY,
    tenant_id           VARCHAR(128) NOT NULL,
    order_id            UUID         NOT NULL,
    saga_id             UUID,
    destination_country VARCHAR(8)   NOT NULL,
    classification_code VARCHAR(64),
    eccn                VARCHAR(128),
    status              VARCHAR(32)  NOT NULL,
    matched_rule_code   VARCHAR(64),
    licence_type        VARCHAR(64),
    authority           VARCHAR(64),
    explanation         TEXT         NOT NULL,
    licence_reference   VARCHAR(128),
    cleared_by          VARCHAR(128),
    determined_at       TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    cleared_at          TIMESTAMPTZ,
    CONSTRAINT uq_order_licence_determinations_tenant_order UNIQUE (tenant_id, order_id),
    CONSTRAINT ck_order_licence_determinations_tenant CHECK (length(btrim(tenant_id)) > 0),
    CONSTRAINT ck_order_licence_determinations_dest CHECK (length(btrim(destination_country)) > 0),
    CONSTRAINT ck_order_licence_determinations_status CHECK (
        status IN ('CLEAR', 'LICENCE_REQUIRED', 'CLEARED_BY_LICENCE')
    ),
    CONSTRAINT ck_order_licence_determinations_cleared CHECK (
        status <> 'CLEARED_BY_LICENCE'
        OR (licence_reference IS NOT NULL AND length(btrim(licence_reference)) > 0
            AND cleared_by IS NOT NULL AND length(btrim(cleared_by)) > 0
            AND cleared_at IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_order_licence_determinations_saga
    ON orders.order_licence_determinations (tenant_id, saga_id)
    WHERE saga_id IS NOT NULL;

COMMENT ON TABLE orders.order_licence_determinations IS
    'DRG-495 / BC-15-03: Tenant-scoped export licence assessments and clearance records per order/saga.';
