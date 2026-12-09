-- =====================================================
-- Flyway Migration V1_5: BC-20 Append-Only Audit Entries (DRG-507 / DEC-030)
-- =====================================================
-- Append-only, hash-chained audit trail in the `orders` schema matching
-- `com.opencrm:audit` (`AuditEntry` entity) and `approval-routing` V1_12.
-- UPDATE and DELETE are rejected at the storage layer by BEFORE triggers.
--
-- Rollback: db/rollback/V1_5__revert_audit_entries.sql (manual, non-CASCADE).
-- =====================================================

CREATE TABLE IF NOT EXISTS orders.audit_entries (
    id             BIGSERIAL    PRIMARY KEY,
    uuid           VARCHAR(36)  NOT NULL UNIQUE,
    tenant_id      VARCHAR(128),
    aggregate_type VARCHAR(100) NOT NULL,
    aggregate_id   VARCHAR(100) NOT NULL,
    principal      VARCHAR(255),
    action         VARCHAR(100) NOT NULL,
    details        TEXT,
    occurred_at    TIMESTAMPTZ  NOT NULL,
    recorded_at    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    previous_hash  VARCHAR(64)  NOT NULL,
    entry_hash     VARCHAR(64)  NOT NULL UNIQUE
);

CREATE INDEX IF NOT EXISTS idx_audit_entries_tenant ON orders.audit_entries (tenant_id);
CREATE INDEX IF NOT EXISTS idx_audit_entries_aggregate ON orders.audit_entries (aggregate_type, aggregate_id);
CREATE INDEX IF NOT EXISTS idx_audit_entries_principal ON orders.audit_entries (principal);
CREATE INDEX IF NOT EXISTS idx_audit_entries_occurred_at ON orders.audit_entries (occurred_at);

CREATE OR REPLACE FUNCTION orders.reject_audit_entries_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'audit_entries is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_entries_no_update
    BEFORE UPDATE ON orders.audit_entries
    FOR EACH ROW EXECUTE FUNCTION orders.reject_audit_entries_mutation();

CREATE TRIGGER trg_audit_entries_no_delete
    BEFORE DELETE ON orders.audit_entries
    FOR EACH ROW EXECUTE FUNCTION orders.reject_audit_entries_mutation();
