-- DRG-493 / BC-15-01: ClassifyProduct stores a ClassificationRecord (ECCN, HS code, country of origin) with the
-- product. One current record per product; reclassifying updates the row and emits ProductClassified again.
--
-- tenant_id is copied from products.tenant_id when the row is first written (the same interim Entra tid,
-- DRG-632/DRG-418; ADR-036 is Proposed). Reads are scoped through the owning product's tenant.
--
-- The CHECKs mirror the API format rules (ClassifyProductRequest). They check shape only, not that a code exists
-- in the Commerce Control List or a tariff schedule.
--
-- Rollback is manual. Flyway Community does not run undo scripts. Apply in the product schema:
--   DROP TABLE IF EXISTS product_classifications;
-- Dropping the table loses every stored classification; export it first if any exist.

SET search_path TO product;

CREATE TABLE product_classifications (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    product_id BIGINT NOT NULL REFERENCES products(id),
    tenant_id VARCHAR(128),
    eccn VARCHAR(32) NOT NULL,
    hs_code VARCHAR(10) NOT NULL,
    country_of_origin VARCHAR(2) NOT NULL,
    classified_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_product_classifications_eccn
        CHECK (eccn ~ '^(EAR99|[0-9][A-E][0-9]{3}(\.[a-z0-9]+)*)$'),
    CONSTRAINT chk_product_classifications_hs_code CHECK (hs_code ~ '^[0-9]{6,10}$'),
    CONSTRAINT chk_product_classifications_country CHECK (country_of_origin ~ '^[A-Z]{2}$')
);

CREATE UNIQUE INDEX uq_product_classifications_product ON product_classifications(product_id) WHERE NOT is_deleted;

COMMENT ON TABLE product_classifications IS
    'DRG-493 / BC-15-01 ClassificationRecord: current export classification of a product (one live row per product).';
COMMENT ON COLUMN product_classifications.eccn IS 'Export Control Classification Number, e.g. 5D002, or EAR99.';
COMMENT ON COLUMN product_classifications.hs_code IS 'Harmonized System code, 6 to 10 digits, no separators.';
COMMENT ON COLUMN product_classifications.country_of_origin IS 'ISO 3166-1 alpha-2 country of origin.';
