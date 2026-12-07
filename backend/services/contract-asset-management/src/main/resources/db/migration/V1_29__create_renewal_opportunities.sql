-- DRG-462 / BC-07-05: durable renewal opportunity ledger in CAM's schema.
-- Partial unique index enforces at most one OPEN renewal opportunity per (tenant_id, contract_id, current_end_date),
-- while CLOSED/CANCELLED terminal rows free the key (renewal-policy-spec.md RN4).

CREATE TABLE renewal_opportunities (
    id                      uuid            PRIMARY KEY,
    tenant_id               uuid            NOT NULL,
    contract_id             uuid            NOT NULL REFERENCES contracts (id),
    contract_number         varchar(128)    NOT NULL,
    customer_account_id     uuid            NOT NULL,
    customer_external_id    varchar(100),
    current_end_date        date            NOT NULL,
    renewal_start_date      date            NOT NULL,
    renewal_end_date        date            NOT NULL,
    renewal_term_months     integer         NOT NULL,
    currency_code           varchar(3)      NOT NULL,
    prior_arr               numeric(19, 2)  NOT NULL,
    uplifted_arr            numeric(19, 2)  NOT NULL,
    uplift_mode             varchar(40)     NOT NULL,
    uplift_percent_points   numeric(7, 4),
    uplift_basis            varchar(40)     NOT NULL,
    uplift_precedence_level varchar(32)     NOT NULL,
    cap_applied             boolean         NOT NULL DEFAULT false,
    floor_applied           boolean         NOT NULL DEFAULT false,
    renewal_policy_id       uuid,
    renewal_policy_version  integer,
    status                  varchar(24)     NOT NULL,
    created_at              timestamptz     NOT NULL DEFAULT now(),
    created_by              varchar(255)    NOT NULL,
    updated_at              timestamptz,
    updated_by              varchar(255),
    version                 integer         NOT NULL DEFAULT 0,

    CONSTRAINT chk_renewal_opportunities_status
        CHECK (status IN ('OPEN', 'CLOSED', 'CANCELLED')),
    CONSTRAINT chk_renewal_opportunities_uplift_mode
        CHECK (uplift_mode IN ('SAME', 'UPLIFT_PCT')),
    CONSTRAINT chk_renewal_opportunities_uplift_basis
        CHECK (uplift_basis IN ('CONTRACTED_NET')),
    CONSTRAINT chk_renewal_opportunities_precedence
        CHECK (uplift_precedence_level IN ('LINE', 'AGREEMENT', 'ACCOUNT', 'DEFAULT')),
    CONSTRAINT chk_renewal_opportunities_term_months
        CHECK (renewal_term_months >= 1),
    CONSTRAINT chk_renewal_opportunities_dates
        CHECK (renewal_start_date = current_end_date + 1 AND renewal_end_date >= renewal_start_date),
    CONSTRAINT chk_renewal_opportunities_arr_nonnegative
        CHECK (prior_arr >= 0 AND uplifted_arr >= 0),
    CONSTRAINT chk_renewal_opportunities_pct_range
        CHECK (uplift_percent_points IS NULL OR (uplift_percent_points >= 0 AND uplift_percent_points <= 100)),
    CONSTRAINT chk_renewal_opportunities_policy_pair
        CHECK ((renewal_policy_id IS NULL AND renewal_policy_version IS NULL)
            OR (renewal_policy_id IS NOT NULL AND renewal_policy_version IS NOT NULL AND renewal_policy_version >= 1))
);

CREATE UNIQUE INDEX uq_renewal_opportunities_open
    ON renewal_opportunities (tenant_id, contract_id, current_end_date)
    WHERE status = 'OPEN';

CREATE INDEX idx_renewal_opportunities_tenant_contract
    ON renewal_opportunities (tenant_id, contract_id, status);
