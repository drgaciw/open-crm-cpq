SET search_path TO pricing;

-- DRG-311 (BC-20-03) calculation trace capture and replay.
-- Additive and nullable only: rows written before this migration keep NULL in every new column, and explain
-- (WaterfallExplainService) keeps reading their waterfall_trace / output_snapshot text as before.
--
--   config_hash               configuration hash of the request (PriceLines); NULL when the request carried none.
--   price_book_version        'pricebook:<id|none>:sha256:<hex>' over the resolved entries actually used.
--   procedure_version         'ruleset:<id>:v<ruleSetVersion>:sha256:<hex>' over the active rules, or 'ruleset:none'.
--   calculation_trace         gzip JSON of CalculationTrace (context, price book resolution, contracted prices,
--                             every line result and waterfall step). Bounded by the application cap
--                             (opencrm.pricing.trace.max-compressed-bytes, default 256 KiB) and, as a backstop,
--                             by the 1 MiB check below.
--   trace_encoding            'gzip+json/v1'.
--   trace_status              CAPTURED, or OVERFLOW when the trace exceeded the cap and only its header was kept.
--   trace_uncompressed_bytes  UTF-8 size of the full trace JSON (also for OVERFLOW).
--   trace_sha256              SHA-256 of the full trace JSON (also for OVERFLOW).
--
-- waterfall_trace and rules_fired are unchanged: waterfall_trace keeps its text form because margin replay
-- (DRG-438) selects rows by its '{"margin":' prefix in SQL; rules_fired stays unassigned (DRG-564 OQ-564-8).
-- Slot: main tip was V17. No backfill.
-- Rollback: db/rollback/V18__drop_pricing_audit_calculation_trace.sql

ALTER TABLE pricing_audit_log
    ADD COLUMN config_hash VARCHAR(64),
    ADD COLUMN price_book_version VARCHAR(255),
    ADD COLUMN procedure_version VARCHAR(255),
    ADD COLUMN calculation_trace BYTEA,
    ADD COLUMN trace_encoding VARCHAR(32),
    ADD COLUMN trace_status VARCHAR(16),
    ADD COLUMN trace_uncompressed_bytes INTEGER,
    ADD COLUMN trace_sha256 VARCHAR(64);

ALTER TABLE pricing_audit_log
    ADD CONSTRAINT pricing_audit_log_trace_status_check
        CHECK (trace_status IS NULL OR trace_status IN ('CAPTURED', 'OVERFLOW')),
    ADD CONSTRAINT pricing_audit_log_calculation_trace_size_check
        CHECK (calculation_trace IS NULL OR octet_length(calculation_trace) <= 1048576);

CREATE INDEX idx_audit_config_hash ON pricing_audit_log (config_hash) WHERE config_hash IS NOT NULL;

COMMENT ON COLUMN pricing_audit_log.calculation_trace IS
    'DRG-311 gzip JSON CalculationTrace (trace_encoding). NULL before V18. Header only when trace_status = OVERFLOW.';
COMMENT ON COLUMN pricing_audit_log.config_hash IS
    'DRG-311 configuration hash of the priced request, NULL when the request carried none.';
