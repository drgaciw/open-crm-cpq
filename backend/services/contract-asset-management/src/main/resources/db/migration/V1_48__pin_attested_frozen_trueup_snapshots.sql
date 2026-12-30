-- Rollback: db/rollback/R1_48__unpin_attested_frozen_trueup_snapshots.sql
-- DRG-570: true-up assessments and TRUE_UP amendment documents pin the attested frozen
-- snapshot id and content hash. Historical assessment rows remain readable with NULL pins.

ALTER TABLE capacity_trueup_assessments
    ADD COLUMN snapshot_id uuid REFERENCES trueup_meter_snapshots (id),
    ADD COLUMN snapshot_content_hash varchar(64),
    ADD COLUMN window_start timestamptz,
    ADD COLUMN window_end timestamptz,
    ADD COLUMN parent_assessment_id uuid REFERENCES capacity_trueup_assessments (id),
    ADD COLUMN correction_approval_ref text,
    ADD COLUMN delta_amount numeric(19, 2);

ALTER TABLE capacity_trueup_assessments
    ADD CONSTRAINT chk_trueup_snapshot_hash_hex
        CHECK (snapshot_content_hash IS NULL OR snapshot_content_hash ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT chk_trueup_snapshot_pin_pair
        CHECK (
            (snapshot_id IS NULL AND snapshot_content_hash IS NULL)
            OR (snapshot_id IS NOT NULL AND snapshot_content_hash IS NOT NULL)
        ),
    ADD CONSTRAINT chk_trueup_window_pair
        CHECK (
            (window_start IS NULL AND window_end IS NULL)
            OR (window_start IS NOT NULL AND window_end IS NOT NULL AND window_end > window_start)
        ),
    ADD CONSTRAINT chk_trueup_correction_pair
        CHECK (
            (parent_assessment_id IS NULL AND correction_approval_ref IS NULL AND delta_amount IS NULL)
            OR (
                parent_assessment_id IS NOT NULL
                AND nullif(btrim(correction_approval_ref), '') IS NOT NULL
                AND delta_amount IS NOT NULL
            )
        );

CREATE UNIQUE INDEX uq_trueup_assessment_snapshot
    ON capacity_trueup_assessments (tenant_id, snapshot_id)
    WHERE snapshot_id IS NOT NULL;

CREATE INDEX idx_trueup_assessment_parent
    ON capacity_trueup_assessments (tenant_id, parent_assessment_id)
    WHERE parent_assessment_id IS NOT NULL;

ALTER TABLE amendment_documents
    ADD COLUMN trueup_snapshot_id uuid REFERENCES trueup_meter_snapshots (id),
    ADD COLUMN trueup_snapshot_content_hash varchar(64);

ALTER TABLE amendment_documents
    ADD CONSTRAINT chk_amendment_trueup_snapshot_hash_hex
        CHECK (
            trueup_snapshot_content_hash IS NULL
            OR trueup_snapshot_content_hash ~ '^[0-9a-f]{64}$'
        ),
    ADD CONSTRAINT chk_amendment_trueup_snapshot_pin_pair
        CHECK (
            (trueup_snapshot_id IS NULL AND trueup_snapshot_content_hash IS NULL)
            OR (trueup_snapshot_id IS NOT NULL AND trueup_snapshot_content_hash IS NOT NULL)
        );
