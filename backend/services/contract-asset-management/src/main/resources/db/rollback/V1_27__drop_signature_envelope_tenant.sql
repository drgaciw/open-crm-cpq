-- Manual rollback of V1_27 (DRG-959). Drops the envelope tenant column and its index.
DROP INDEX IF EXISTS idx_signature_envelope_tenant;
ALTER TABLE signature_envelopes DROP COLUMN IF EXISTS tenant_id;
