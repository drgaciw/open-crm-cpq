-- DRG-557 (Capacity meter definitions) + DRG-470 / BC-09-02 (Idempotent usage ingestion) in CAM's schema.
-- No hardcoded SET search_path (matches V1_29; Flyway/datasource defaultSchema selects the schema).

CREATE TABLE meter_definitions (
    id                       uuid            PRIMARY KEY,
    tenant_id                uuid            NOT NULL,
    metric_code              varchar(100)    NOT NULL,
    metric_category          varchar(32)     NOT NULL,
    display_name             varchar(200)    NOT NULL,
    unit_of_measure          varchar(64)     NOT NULL,
    late_arrival_grace_hours integer         NOT NULL DEFAULT 24,
    active                   boolean         NOT NULL DEFAULT true,
    description              varchar(500),
    created_at               timestamptz     NOT NULL DEFAULT now(),
    created_by               varchar(255)    NOT NULL,
    updated_at               timestamptz,
    updated_by               varchar(255),
    version                  integer         NOT NULL DEFAULT 0,

    CONSTRAINT uq_meter_definitions_tenant_metric
        UNIQUE (tenant_id, metric_code),
    CONSTRAINT chk_meter_definitions_category
        CHECK (metric_category IN ('CORE', 'PVU', 'TB', 'SESSION', 'API_CALL', 'OTHER')),
    CONSTRAINT chk_meter_definitions_metric_not_blank
        CHECK (length(btrim(metric_code)) > 0),
    CONSTRAINT chk_meter_definitions_display_not_blank
        CHECK (length(btrim(display_name)) > 0),
    CONSTRAINT chk_meter_definitions_unit_not_blank
        CHECK (length(btrim(unit_of_measure)) > 0),
    CONSTRAINT chk_meter_definitions_grace_non_negative
        CHECK (late_arrival_grace_hours >= 0)
);

CREATE INDEX idx_meter_definitions_tenant_code
    ON meter_definitions (tenant_id, metric_code);

CREATE TABLE usage_records (
    id                uuid            PRIMARY KEY,
    tenant_id         uuid            NOT NULL,
    idempotency_key   varchar(200)    NOT NULL,
    payload_digest    varchar(64)     NOT NULL,
    subscription_id   varchar(128)    NOT NULL,
    contract_id       varchar(128),
    metric_code       varchar(100)    NOT NULL,
    quantity          numeric(19, 4)  NOT NULL,
    unit_of_measure   varchar(64)     NOT NULL,
    window_start      timestamptz     NOT NULL,
    window_end        timestamptz     NOT NULL,
    ingested_at       timestamptz     NOT NULL,
    late_arrival      boolean         NOT NULL DEFAULT false,
    source_system     varchar(128)    NOT NULL,
    source_reference  varchar(255),
    created_at        timestamptz     NOT NULL DEFAULT now(),
    created_by        varchar(255)    NOT NULL,
    version           integer         NOT NULL DEFAULT 0,

    CONSTRAINT uq_usage_records_tenant_idempotency
        UNIQUE (tenant_id, idempotency_key),
    CONSTRAINT fk_usage_records_meter
        FOREIGN KEY (tenant_id, metric_code) REFERENCES meter_definitions (tenant_id, metric_code),
    CONSTRAINT chk_usage_records_quantity_non_negative
        CHECK (quantity >= 0),
    CONSTRAINT chk_usage_records_window
        CHECK (window_end > window_start),
    CONSTRAINT chk_usage_records_digest_hex
        CHECK (payload_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_usage_records_idempotency_not_blank
        CHECK (length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_usage_records_subscription_not_blank
        CHECK (length(btrim(subscription_id)) > 0),
    CONSTRAINT chk_usage_records_unit_not_blank
        CHECK (length(btrim(unit_of_measure)) > 0),
    CONSTRAINT chk_usage_records_source_not_blank
        CHECK (length(btrim(source_system)) > 0)
);

CREATE INDEX idx_usage_records_period_lookup
    ON usage_records (tenant_id, subscription_id, metric_code, window_start, window_end);

CREATE INDEX idx_usage_records_tenant_sub
    ON usage_records (tenant_id, subscription_id, window_start);
