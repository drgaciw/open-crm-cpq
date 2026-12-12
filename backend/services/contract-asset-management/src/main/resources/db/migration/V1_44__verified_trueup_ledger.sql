-- Rollback: db/rollback/V1_44__drop_verified_trueup_ledger.sql
-- Populated only by trusted contract verification, never from the rating request.
CREATE TABLE verified_trueup_terms (
    snapshot_id uuid PRIMARY KEY REFERENCES trueup_meter_snapshots(id),
    tenant_id uuid NOT NULL,
    snapshot_hash varchar(64) NOT NULL CHECK (snapshot_hash ~ '^[0-9a-f]{64}$'),
    policy_id uuid NOT NULL,
    policy_version integer NOT NULL CHECK (policy_version > 0),
    source_ref text NOT NULL CHECK (btrim(source_ref) <> ''),
    metric_unit text NOT NULL CHECK (btrim(metric_unit) <> ''),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    entitlement numeric(19,4) NOT NULL CHECK (entitlement > 0),
    tolerance_pct numeric(19,4) NOT NULL CHECK (tolerance_pct >= 0),
    pack_size numeric(19,4) NOT NULL CHECK (pack_size > 0),
    unit_rate numeric(19,4) NOT NULL CHECK (unit_rate >= 0),
    whole_units boolean NOT NULL,
    pricing_mode text NOT NULL DEFAULT 'EXCESS_ONLY' CHECK (pricing_mode IN ('EXCESS_ONLY','CLIFF')),
    signed_exception_ref text,
    field_sources jsonb NOT NULL CHECK (jsonb_typeof(field_sources)='object' AND field_sources ?&
        ARRAY['entitlement','tolerance_pct','pack_size','unit_rate','whole_units','pricing_mode','currency','metric_unit']),
    prior_id uuid,
    correction_approval text,
    CHECK (pricing_mode <> 'CLIFF' OR nullif(btrim(signed_exception_ref),'') IS NOT NULL),
    CHECK ((prior_id IS NULL AND correction_approval IS NULL) OR
           (prior_id IS NOT NULL AND nullif(btrim(correction_approval),'') IS NOT NULL)),
    UNIQUE (tenant_id,snapshot_id)
);
CREATE TABLE verified_trueup_ledger (
    id uuid PRIMARY KEY,
    tenant_id uuid NOT NULL,
    snapshot_id uuid NOT NULL UNIQUE,
    contract_id uuid NOT NULL,
    subscription_id text NOT NULL,
    metric_code text NOT NULL,
    window_start timestamptz NOT NULL,
    window_end timestamptz NOT NULL CHECK (window_end > window_start),
    prior_id uuid UNIQUE REFERENCES verified_trueup_ledger(id),
    peak numeric(19,4) NOT NULL,
    threshold numeric(19,4) NOT NULL,
    raw_excess numeric(19,4) NOT NULL,
    packs numeric(19,0) NOT NULL,
    amount numeric(19,2) NOT NULL CHECK (amount >= 0),
    proposed_difference numeric(19,2),
    trace_digest text NOT NULL,
    assessed_by text NOT NULL CHECK (btrim(assessed_by) <> ''),
    assessed_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((prior_id IS NULL) = (proposed_difference IS NULL)),
    FOREIGN KEY (tenant_id,snapshot_id) REFERENCES verified_trueup_terms(tenant_id,snapshot_id)
);
CREATE UNIQUE INDEX uq_verified_trueup_window ON verified_trueup_ledger
    (tenant_id,contract_id,subscription_id,metric_code,window_start,window_end) WHERE prior_id IS NULL;
ALTER TABLE verified_trueup_terms ADD CONSTRAINT fk_trueup_prior FOREIGN KEY (prior_id) REFERENCES verified_trueup_ledger(id);
CREATE FUNCTION reject_trueup_ledger_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Verified true-up records are immutable; submit a linked revision';
END;
$$;
CREATE TRIGGER keep_verified_terms BEFORE UPDATE OR DELETE ON verified_trueup_terms
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_ledger_change();
CREATE TRIGGER keep_verified_assessments BEFORE UPDATE OR DELETE ON verified_trueup_ledger
    FOR EACH ROW EXECUTE FUNCTION reject_trueup_ledger_change();
