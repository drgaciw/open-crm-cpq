SET search_path TO pricing;

-- DRG-530 (BC-03-14, margin review M5): replicate the catalog's unit of measure into pricing's catalog replica so the
-- F-2 cost import can reject a row whose billing unit differs from the catalog's.
-- Additive and nullable only: existing rows keep NULL until product-service publishes ProductDefined or ProductRevised
-- for them, and the import keeps falling back to metadata billingUnit (then counts the row unitUnchecked) meanwhile.
--
--   unit_of_measure        product-service products.unit_of_measure (VARCHAR(50) there), as of the latest event applied.
--   unit_of_measure_as_of  definedAt / revisedAt of that event; an older event delivered later is ignored.
-- Manual rollback: db/rollback/V19__drop_pricing_products_unit_of_measure.sql.
ALTER TABLE pricing_products
    ADD COLUMN unit_of_measure VARCHAR(50),
    ADD COLUMN unit_of_measure_as_of TIMESTAMPTZ;
