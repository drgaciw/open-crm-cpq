-- DRG-959 (AC-3). Envelopes get an owning tenant so send, void and get can be scoped to the caller's tenant.
-- Nullable: rows created before this migration stay NULL and are hidden from tenant-scoped callers (same rule as
-- subscriptions, DRG-958). No backfill here; see docs/plans/drg-959-ac3-envelope-tenant-backfill.md.
ALTER TABLE signature_envelopes ADD COLUMN tenant_id UUID;

CREATE INDEX idx_signature_envelope_tenant ON signature_envelopes (tenant_id);
