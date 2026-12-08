-- DRG-569 / DEC-016 Decision 4: additive extension of capacity_trueup_assessments for
-- P95 / END_OF_PERIOD aggregations, FROM_FIRST_EXCEEDANCE / FROM_WINDOW_START backdating,
-- overage rate modes (CONTRACTED / LIST / MULTIPLIER), arrears breakdown, and AT_RENEWAL shortfall.
-- V1_31 remains immutable; no hardcoded SET search_path (matches V1_29..V1_31).

ALTER TABLE capacity_trueup_assessments
    DROP CONSTRAINT chk_trueup_aggregation,
    DROP CONSTRAINT chk_trueup_backdating,
    ADD COLUMN overage_rate_mode       varchar(16)    NOT NULL DEFAULT 'CONTRACTED',
    ADD COLUMN overage_multiplier      numeric(19, 4),
    ADD COLUMN licence_amount          numeric(19, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN excess_core_months      numeric(19, 4) NOT NULL DEFAULT 0.0000,
    ADD COLUMN backdating_amount       numeric(19, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN carry_forward_shortfall numeric(19, 4) NOT NULL DEFAULT 0.0000,
    ADD CONSTRAINT chk_trueup_aggregation
        CHECK (aggregation IN ('PEAK', 'AVERAGE', 'SUM', 'P95', 'END_OF_PERIOD')),
    ADD CONSTRAINT chk_trueup_backdating
        CHECK (backdating_rule IN ('NONE', 'EFFECTIVE_DATE', 'PERIOD_START', 'FROM_FIRST_EXCEEDANCE', 'FROM_WINDOW_START')),
    ADD CONSTRAINT chk_trueup_overage_rate_mode
        CHECK (overage_rate_mode IN ('CONTRACTED', 'LIST', 'MULTIPLIER')),
    ADD CONSTRAINT chk_trueup_overage_multiplier
        CHECK (overage_multiplier IS NULL OR overage_multiplier > 0),
    ADD CONSTRAINT chk_trueup_extended_amounts_non_negative
        CHECK (licence_amount >= 0 AND excess_core_months >= 0
            AND backdating_amount >= 0 AND carry_forward_shortfall >= 0);
