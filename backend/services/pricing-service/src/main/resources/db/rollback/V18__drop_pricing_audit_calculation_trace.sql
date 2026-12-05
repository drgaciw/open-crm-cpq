-- Manual rollback for V18__pricing_audit_calculation_trace.sql (DRG-311). Not on the Flyway location, never run
-- automatically. Run only after the application version that writes these columns is rolled back: the entity maps
-- them and ddl-auto=validate fails without them. Dropping calculation_trace discards the recorded traces, so the
-- calculations priced since V18 can no longer be replayed; the legacy text columns are untouched.
-- After running it, delete the V18 row from pricing.flyway_schema_history.
SET search_path TO pricing;

DROP INDEX IF EXISTS idx_audit_config_hash;

ALTER TABLE pricing_audit_log
    DROP CONSTRAINT IF EXISTS pricing_audit_log_calculation_trace_size_check,
    DROP CONSTRAINT IF EXISTS pricing_audit_log_trace_status_check;

ALTER TABLE pricing_audit_log
    DROP COLUMN IF EXISTS trace_sha256,
    DROP COLUMN IF EXISTS trace_uncompressed_bytes,
    DROP COLUMN IF EXISTS trace_status,
    DROP COLUMN IF EXISTS trace_encoding,
    DROP COLUMN IF EXISTS calculation_trace,
    DROP COLUMN IF EXISTS procedure_version,
    DROP COLUMN IF EXISTS price_book_version,
    DROP COLUMN IF EXISTS config_hash;
