SET search_path TO pricing;

-- DRG-438 (BC-03-08) guidance bands: floor/target/ceiling margin percentages per
-- segment, optional product and volume range, versioned by effective-dated windows.
--
-- V12 (currency rates) and V13 (cost basis) are reserved by other pending PRs; this
-- migration is V14 deliberately.
--
-- Semantics:
--   * product_external_id NULL = band applies to every product in the segment.
--   * volume range is half-open [volume_from, volume_to); volume_to NULL = open-ended.
--   * effective window is inclusive [effective_from, effective_to]; effective_to NULL = open
--     (same inclusive convention as V11).
--   * floor/target/ceiling are margin fractions (0.2000 = 20%).
--   * band_set_version is a human label of the published band set (e.g. '2026-H1'); the row id
--     is the precise "source" reported with every lookup.
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE guidance_bands (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    segment VARCHAR(30) NOT NULL,
    product_external_id VARCHAR(255),
    volume_from NUMERIC(19,4) NOT NULL DEFAULT 0,
    volume_to NUMERIC(19,4),
    floor_pct NUMERIC(7,4) NOT NULL,
    target_pct NUMERIC(7,4) NOT NULL,
    ceiling_pct NUMERIC(7,4) NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    band_set_version VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(255),
    updated_by VARCHAR(255),
    version BIGINT DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT guidance_bands_pct_range
        CHECK (floor_pct >= 0 AND ceiling_pct <= 1),
    CONSTRAINT guidance_bands_pct_order
        CHECK (floor_pct <= target_pct AND target_pct <= ceiling_pct),
    CONSTRAINT guidance_bands_volume_range
        CHECK (volume_from >= 0 AND (volume_to IS NULL OR volume_to > volume_from)),
    CONSTRAINT guidance_bands_effective_window
        CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT guidance_bands_no_overlap
        EXCLUDE USING gist (
            segment WITH =,
            (COALESCE(product_external_id, '')) WITH =,
            numrange(volume_from, volume_to, '[)') WITH &&,
            daterange(effective_from, effective_to, '[]') WITH &&
        )
        WHERE (is_deleted = false)
);

CREATE INDEX idx_guidance_band_lookup
    ON guidance_bands (segment, product_external_id, effective_from)
    WHERE is_deleted = false;
