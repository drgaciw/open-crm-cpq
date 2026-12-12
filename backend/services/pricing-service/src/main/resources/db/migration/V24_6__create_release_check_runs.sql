-- Rollback: db/rollback/V24_6__drop_release_check_runs.sql
-- Manual only, after disabling release checks and confirming the table is empty.
-- DRG-1057: tenant-scoped offline release evidence and independent verdicts.
SET search_path TO pricing;

CREATE TABLE release_check_runs (
    tenant_id VARCHAR(128) NOT NULL,
    run_id UUID NOT NULL,
    book VARCHAR(255) NOT NULL,
    author TEXT NOT NULL,
    -- Keep the exact serialized snapshots, including numeric scale and field order for replay.
    plan_json TEXT NOT NULL,
    evidence_json TEXT,
    digest VARCHAR(64),
    is_current BOOLEAN NOT NULL DEFAULT TRUE,
    hold BOOLEAN NOT NULL DEFAULT TRUE,
    reviewer TEXT,
    reason VARCHAR(500),
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    reviewed_at TIMESTAMPTZ,
    PRIMARY KEY (tenant_id, run_id),
    CONSTRAINT chk_release_check_completion CHECK (
        (completed_at IS NULL AND evidence_json IS NULL AND digest IS NULL AND hold)
        OR (completed_at IS NOT NULL AND evidence_json IS NOT NULL AND digest IS NOT NULL
            AND digest ~ '^[0-9a-f]{64}$')
    ),
    CONSTRAINT chk_release_check_review CHECK (
        (reviewer IS NULL AND reason IS NULL AND reviewed_at IS NULL)
        OR (reviewer IS NOT NULL AND reviewer <> author AND btrim(reviewer) <> ''
            AND reason IS NOT NULL AND btrim(reason) <> '' AND reviewed_at IS NOT NULL AND NOT hold)
    )
);

CREATE UNIQUE INDEX uq_release_check_current_book
    ON release_check_runs (tenant_id, book) WHERE is_current;
