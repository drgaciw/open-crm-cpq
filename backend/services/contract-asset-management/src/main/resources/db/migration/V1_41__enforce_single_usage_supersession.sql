-- DRG-1019: Prevent repeated supersession of the same usage reading at the database level.
-- Strictly additive partial unique index (no hardcoded SET search_path, matching CAM V1_29..V1_40).
CREATE UNIQUE INDEX uq_usage_records_single_supersession
    ON usage_records (tenant_id, supersedes_record_id)
    WHERE supersedes_record_id IS NOT NULL;
