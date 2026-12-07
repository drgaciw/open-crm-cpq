-- Rollback: db/rollback/V1_18__drop_decision_records.sql
-- DRG-310 / BC-20-02: RecordDecision. One who/what/why row per approval verdict, written from the
-- ApprovalGranted and ApprovalRejected events by the decision-ledger consumer, in the same transaction as the
-- DecisionRecorded outbox row. approval-routing hosts the ledger until BC-20 has its own service (pending owner
-- confirmation). UPDATE and DELETE are rejected by trigger, as for audit_entries (V1_12).

CREATE TABLE decision_records (
    id BIGSERIAL PRIMARY KEY,
    uuid VARCHAR(36) NOT NULL UNIQUE,
    decision_type VARCHAR(32) NOT NULL,
    verdict VARCHAR(32) NOT NULL,
    quote_id VARCHAR(255) NOT NULL,
    quote_version VARCHAR(64),
    tenant_id VARCHAR(128),
    approval_request_id BIGINT REFERENCES approval_requests(id),
    approver_id VARCHAR(255),
    rationale TEXT,
    thresholds TEXT,
    correlation_id VARCHAR(200) NOT NULL,
    source_event_type VARCHAR(64) NOT NULL,
    source_event_id VARCHAR(200) NOT NULL,
    decided_at TIMESTAMPTZ,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    created_by VARCHAR(100),
    updated_by VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT chk_decision_records_type CHECK (decision_type IN ('APPROVAL')),
    CONSTRAINT chk_decision_records_verdict CHECK (verdict IN ('GRANTED', 'REJECTED')),
    CONSTRAINT uq_decision_records_source_event UNIQUE (source_event_type, source_event_id),
    CONSTRAINT uq_decision_records_approval_verdict UNIQUE (approval_request_id, verdict)
);

CREATE INDEX idx_decision_records_correlation ON decision_records (correlation_id, decided_at, id);
CREATE INDEX idx_decision_records_quote ON decision_records (quote_id, decided_at, id);
CREATE INDEX idx_decision_records_tenant ON decision_records (tenant_id);

CREATE FUNCTION reject_decision_records_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'decision_records is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_decision_records_no_update
    BEFORE UPDATE ON decision_records
    FOR EACH ROW EXECUTE FUNCTION reject_decision_records_mutation();

CREATE TRIGGER trg_decision_records_no_delete
    BEFORE DELETE ON decision_records
    FOR EACH ROW EXECUTE FUNCTION reject_decision_records_mutation();
