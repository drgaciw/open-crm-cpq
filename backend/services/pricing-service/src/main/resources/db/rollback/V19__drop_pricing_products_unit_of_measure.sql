-- Manual rollback for V19__pricing_products_unit_of_measure.sql (DRG-530). Not on the Flyway location, never run
-- automatically. Run only after the application version that maps these columns is rolled back: the entity maps them
-- and ddl-auto=validate fails without them. Dropping them discards the replicated units; the cost import then checks
-- the unit only where metadata carries billingUnit again (rows counted unitUnchecked), as before V19.
-- After running it, delete the V19 row from pricing.flyway_schema_history.
SET search_path TO pricing;

ALTER TABLE pricing_products
    DROP COLUMN IF EXISTS unit_of_measure_as_of,
    DROP COLUMN IF EXISTS unit_of_measure;
