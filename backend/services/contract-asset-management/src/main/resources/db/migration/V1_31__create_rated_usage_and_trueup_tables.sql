-- DRG-471 (BC-09-03 rated usage periods) + DRG-569 (capacity true-up assessments)
-- + BC-20-01 append-only audit_entries in CAM's schema.
-- No hardcoded SET search_path (matches V1_29 and V1_30).

CREATE TABLE rated_usage_periods (
    id                      uuid            PRIMARY KEY,
    tenant_id               uuid            NOT NULL,
    subscription_id         varchar(128)    NOT NULL,
    contract_id             varchar(128),
    metric_code             varchar(100)    NOT NULL,
    billing_period_start    date            NOT NULL,
    billing_period_end      date            NOT NULL,
    total_quantity          numeric(19, 4)  NOT NULL,
    included_record_count   integer         NOT NULL,
    excluded_late_count     integer         NOT NULL,
    rated_amount            numeric(19, 2)  NOT NULL,
    effective_unit_rate     numeric(19, 4)  NOT NULL,
    currency_code           varchar(3)      NOT NULL,
    tier_model              varchar(20)     NOT NULL,
    rate_schedule_uuid      varchar(64)     NOT NULL,
    rate_schedule_version   integer         NOT NULL,
    frozen                  boolean         NOT NULL DEFAULT true,
    trace_digest            varchar(64)     NOT NULL,
    audit_entry_hash        varchar(64),
    rated_at                timestamptz     NOT NULL,
    rated_by                varchar(255)    NOT NULL,
    version                 integer         NOT NULL DEFAULT 0,

    CONSTRAINT uq_rated_usage_period_key
        UNIQUE (tenant_id, subscription_id, metric_code, billing_period_start, billing_period_end),
    CONSTRAINT chk_rated_usage_period_dates
        CHECK (billing_period_end >= billing_period_start),
    CONSTRAINT chk_rated_usage_non_negative
        CHECK (total_quantity >= 0 AND rated_amount >= 0 AND effective_unit_rate >= 0),
    CONSTRAINT chk_rated_usage_counts
        CHECK (included_record_count >= 0 AND excluded_late_count >= 0),
    CONSTRAINT chk_rated_usage_currency_format
        CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_rated_usage_tier_model
        CHECK (tier_model IN ('GRADUATED', 'VOLUME', 'STAIRSTEP')),
    CONSTRAINT chk_rated_usage_schedule_version
        CHECK (rate_schedule_version >= 1),
    CONSTRAINT chk_rated_usage_trace_digest
        CHECK (trace_digest ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_rated_usage_periods_tenant_sub
    ON rated_usage_periods (tenant_id, subscription_id, metric_code, billing_period_start);

CREATE TABLE capacity_trueup_assessments (
    id                      uuid            PRIMARY KEY,
    tenant_id               uuid            NOT NULL,
    subscription_id         varchar(128)    NOT NULL,
    contract_id             varchar(128),
    metric_code             varchar(100)    NOT NULL,
    currency_code           varchar(3)      NOT NULL,
    assessment_date         date            NOT NULL,
    outcome                 varchar(32)     NOT NULL,
    winning_scope           varchar(32)     NOT NULL,
    winning_policy_id       uuid,
    winning_policy_version  integer,
    aggregation             varchar(16)     NOT NULL,
    measured_usage          numeric(19, 4)  NOT NULL,
    contracted_entitlement  numeric(19, 4)  NOT NULL,
    tolerance_threshold     numeric(19, 4)  NOT NULL,
    raw_exceedance          numeric(19, 4)  NOT NULL,
    rounded_overage_units   numeric(19, 4)  NOT NULL,
    pack_size               numeric(19, 4)  NOT NULL,
    overage_unit_rate       numeric(19, 4)  NOT NULL,
    true_up_amount          numeric(19, 2)  NOT NULL,
    backdating_rule         varchar(32)     NOT NULL,
    true_down_rule          varchar(32)     NOT NULL,
    snapshot_frozen         boolean         NOT NULL DEFAULT false,
    trace_digest            varchar(64)     NOT NULL,
    audit_entry_hash        varchar(64),
    assessed_at             timestamptz     NOT NULL,
    assessed_by             varchar(255)    NOT NULL,
    version                 integer         NOT NULL DEFAULT 0,

    CONSTRAINT chk_trueup_currency_format
        CHECK (currency_code ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_trueup_outcome
        CHECK (outcome IN ('NO_EXCEEDANCE', 'WITHIN_TOLERANCE', 'TRUE_UP_REQUIRED', 'FROZEN_SKIPPED')),
    CONSTRAINT chk_trueup_scope
        CHECK (winning_scope IN ('CLAUSE', 'LINE', 'AGREEMENT', 'ACCOUNT', 'DEFAULT')),
    CONSTRAINT chk_trueup_aggregation
        CHECK (aggregation IN ('PEAK', 'AVERAGE', 'SUM')),
    CONSTRAINT chk_trueup_backdating
        CHECK (backdating_rule IN ('NONE', 'EFFECTIVE_DATE', 'PERIOD_START')),
    CONSTRAINT chk_trueup_truedown
        CHECK (true_down_rule IN ('NEVER', 'AT_RENEWAL', 'ALLOWED')),
    CONSTRAINT chk_trueup_amounts_non_negative
        CHECK (measured_usage >= 0 AND contracted_entitlement >= 0 AND tolerance_threshold >= 0
            AND raw_exceedance >= 0 AND rounded_overage_units >= 0
            AND pack_size > 0 AND overage_unit_rate >= 0 AND true_up_amount >= 0),
    CONSTRAINT chk_trueup_trace_digest
        CHECK (trace_digest ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_trueup_assessments_tenant_sub
    ON capacity_trueup_assessments (tenant_id, subscription_id, metric_code, assessment_date);

-- BC-20-01 append-only hash-chained audit trail matching AuditEntry.java, approval-routing V1_12,
-- and pricing-service V16. UPDATE and DELETE are rejected at the storage layer by trigger.
CREATE TABLE audit_entries (
    id              BIGSERIAL       PRIMARY KEY,
    uuid            VARCHAR(36)     NOT NULL UNIQUE,
    tenant_id       VARCHAR(128),
    aggregate_type  VARCHAR(100)    NOT NULL,
    aggregate_id    VARCHAR(100)    NOT NULL,
    principal       VARCHAR(255),
    action          VARCHAR(100)    NOT NULL,
    details         TEXT,
    occurred_at     TIMESTAMPTZ     NOT NULL,
    recorded_at     TIMESTAMPTZ     NOT NULL DEFAULT NOW(),
    previous_hash   VARCHAR(64)     NOT NULL,
    entry_hash      VARCHAR(64)     NOT NULL UNIQUE
);

CREATE INDEX idx_audit_entries_tenant ON audit_entries (tenant_id);
CREATE INDEX idx_audit_entries_aggregate ON audit_entries (aggregate_type, aggregate_id);
CREATE INDEX idx_audit_entries_principal ON audit_entries (principal);
CREATE INDEX idx_audit_entries_occurred_at ON audit_entries (occurred_at);

CREATE FUNCTION reject_audit_entries_mutation() RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'audit_entries is append-only: % is not permitted', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_entries_no_update
    BEFORE UPDATE ON audit_entries
    FOR EACH ROW EXECUTE FUNCTION reject_audit_entries_mutation();

CREATE TRIGGER trg_audit_entries_no_delete
    BEFORE DELETE ON audit_entries
    FOR EACH ROW EXECUTE FUNCTION reject_audit_entries_mutation();
