-- DRG-570 (Meter reading provenance, attestation, disputes, and frozen SHA-256 true-up snapshots).
-- Strictly additive migration (no hardcoded SET search_path, matching CAM V1_29..V1_34).
-- Manual non-cascading rollback: db/rollback/V1_35__revert_meter_provenance_and_frozen_snapshots.sql

ALTER TABLE usage_records
    ADD COLUMN reading_status varchar(24) NOT NULL DEFAULT 'PROVISIONAL',
    ADD COLUMN source_kind varchar(32) NOT NULL DEFAULT 'INTERNAL_TELEMETRY',
    ADD COLUMN attested_by varchar(255),
    ADD COLUMN attested_at timestamptz,
    ADD COLUMN attestation_method varchar(64),
    ADD COLUMN supersedes_record_id uuid REFERENCES usage_records (id),
    ADD CONSTRAINT chk_usage_records_reading_status
        CHECK (reading_status IN ('PROVISIONAL', 'ATTESTED', 'DISPUTED', 'CORRECTED')),
    ADD CONSTRAINT chk_usage_records_source_kind
        CHECK (source_kind IN ('CUSTOMER_DECLARATION', 'LICENCE_SERVER_LOG', 'INTERNAL_TELEMETRY')),
    ADD CONSTRAINT chk_usage_records_attestation_fields
        CHECK (
            reading_status <> 'ATTESTED'
            OR (
                attested_by IS NOT NULL
                AND length(btrim(attested_by)) > 0
                AND lower(btrim(attested_by)) <> 'system'
                AND attested_at IS NOT NULL
                AND attestation_method IS NOT NULL
                AND length(btrim(attestation_method)) > 0
            )
        ),
    ADD CONSTRAINT chk_usage_records_no_self_supersede
        CHECK (supersedes_record_id IS NULL OR supersedes_record_id <> id);

CREATE TABLE trueup_meter_snapshots (
    id              uuid         PRIMARY KEY,
    tenant_id       uuid         NOT NULL,
    contract_id     uuid         NOT NULL,
    subscription_id varchar(128) NOT NULL,
    metric_code     varchar(100) NOT NULL,
    window_start    timestamptz  NOT NULL,
    window_end      timestamptz  NOT NULL,
    status          varchar(16)  NOT NULL DEFAULT 'OPEN',
    content_hash    varchar(64),
    frozen_at       timestamptz,
    frozen_by       varchar(255),
    policy_version  varchar(64)  NOT NULL,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      varchar(255) NOT NULL,
    version         integer      NOT NULL DEFAULT 0,
    CONSTRAINT chk_trueup_meter_snapshots_status
        CHECK (status IN ('OPEN', 'FROZEN')),
    CONSTRAINT chk_trueup_meter_snapshots_window
        CHECK (window_end > window_start),
    CONSTRAINT chk_trueup_meter_snapshots_hash_hex
        CHECK (content_hash IS NULL OR content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_trueup_meter_snapshots_frozen_fields
        CHECK (
            (status = 'OPEN' AND content_hash IS NULL AND frozen_at IS NULL AND frozen_by IS NULL)
            OR (status = 'FROZEN' AND content_hash IS NOT NULL AND frozen_at IS NOT NULL AND frozen_by IS NOT NULL)
        )
);

CREATE INDEX idx_trueup_meter_snapshots_tenant_sub
    ON trueup_meter_snapshots (tenant_id, subscription_id, metric_code, window_start, window_end);

CREATE FUNCTION reject_frozen_trueup_snapshot_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status = 'FROZEN' THEN
        RAISE EXCEPTION 'trueup_meter_snapshots row % is FROZEN and immutable (op=%)', OLD.id, TG_OP
            USING ERRCODE = '42501';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_trueup_meter_snapshots_frozen_immutable
    BEFORE UPDATE OR DELETE ON trueup_meter_snapshots
    FOR EACH ROW
    EXECUTE FUNCTION reject_frozen_trueup_snapshot_mutation();

CREATE TABLE trueup_meter_snapshot_readings (
    id              uuid           PRIMARY KEY,
    tenant_id       uuid           NOT NULL,
    snapshot_id     uuid           NOT NULL REFERENCES trueup_meter_snapshots (id),
    usage_record_id uuid           NOT NULL REFERENCES usage_records (id),
    pinned_quantity numeric(19, 4) NOT NULL,
    pinned_status   varchar(24)    NOT NULL,
    pinned_digest   varchar(64)    NOT NULL,
    created_at      timestamptz    NOT NULL DEFAULT now(),
    CONSTRAINT uq_trueup_snapshot_reading UNIQUE (snapshot_id, usage_record_id),
    CONSTRAINT chk_trueup_snapshot_reading_status
        CHECK (pinned_status IN ('PROVISIONAL', 'ATTESTED', 'DISPUTED', 'CORRECTED')),
    CONSTRAINT chk_trueup_snapshot_reading_digest_hex
        CHECK (pinned_digest ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_trueup_snapshot_readings_usage_record
    ON trueup_meter_snapshot_readings (tenant_id, usage_record_id);

CREATE FUNCTION reject_frozen_snapshot_reading_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    parent_status varchar(16);
BEGIN
    SELECT status INTO parent_status
      FROM trueup_meter_snapshots
     WHERE id = OLD.snapshot_id;
    IF parent_status = 'FROZEN' THEN
        RAISE EXCEPTION 'trueup_meter_snapshot_readings for FROZEN snapshot % is immutable (op=%)', OLD.snapshot_id, TG_OP
            USING ERRCODE = '42501';
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_trueup_snapshot_readings_frozen_immutable
    BEFORE UPDATE OR DELETE ON trueup_meter_snapshot_readings
    FOR EACH ROW
    EXECUTE FUNCTION reject_frozen_snapshot_reading_mutation();

CREATE TABLE meter_reading_disputes (
    id               uuid         PRIMARY KEY,
    tenant_id        uuid         NOT NULL,
    usage_record_id  uuid         NOT NULL REFERENCES usage_records (id),
    snapshot_id      uuid         REFERENCES trueup_meter_snapshots (id),
    post_freeze      boolean      NOT NULL DEFAULT false,
    status           varchar(24)  NOT NULL,
    writes_snapshot  boolean      NOT NULL DEFAULT false,
    reopens_snapshot boolean      NOT NULL DEFAULT false,
    applied          boolean      NOT NULL DEFAULT false,
    reason           text         NOT NULL,
    opened_by        varchar(255) NOT NULL,
    opened_at        timestamptz  NOT NULL DEFAULT now(),
    resolved_by      varchar(255),
    resolved_at      timestamptz,
    resolution_note  text,
    version          integer      NOT NULL DEFAULT 0,
    CONSTRAINT chk_meter_disputes_status
        CHECK (status IN ('OPEN', 'CREDIT_NOTE_PROPOSED', 'RESOLVED', 'REJECTED')),
    CONSTRAINT chk_meter_disputes_post_freeze_no_reopen
        CHECK (NOT post_freeze OR (writes_snapshot = false AND reopens_snapshot = false AND applied = false))
);

CREATE INDEX idx_meter_reading_disputes_record
    ON meter_reading_disputes (tenant_id, usage_record_id, opened_at);

CREATE INDEX idx_meter_reading_disputes_snapshot
    ON meter_reading_disputes (tenant_id, snapshot_id);
