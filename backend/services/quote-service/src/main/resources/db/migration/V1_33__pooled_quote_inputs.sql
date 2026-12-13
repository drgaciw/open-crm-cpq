SET search_path TO quote;

-- No default or backfill. These pins are not writable through the seller DTOs.
ALTER TABLE quotes
    ADD COLUMN pool_version VARCHAR(128),
    ADD COLUMN pool_input_hash VARCHAR(64);
ALTER TABLE quote_line_items
    ADD COLUMN service_start DATE,
    ADD COLUMN service_end_exclusive DATE,
    ADD COLUMN pool_bundle_id VARCHAR(128);

-- Tenant-scoped read model of product-service's BundleComposed v1 full replacements.
CREATE TABLE pool_bundle_catalog (
    tenant_id VARCHAR(128) NOT NULL,
    bundle_id VARCHAR(128) NOT NULL,
    composed_at TIMESTAMPTZ NOT NULL,
    component_skus JSONB NOT NULL,
    PRIMARY KEY (tenant_id, bundle_id)
);
