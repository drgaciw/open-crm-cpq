-- DRG-554 (Co-termination policy snapshot columns — agreement merge strictly NOT selected, zero merged_from_ids)
-- & DRG-572 (One-time & retroactive charge paired service period columns).
-- Strictly additive migration (no hardcoded SET search_path, matching CAM V1_29..V1_35).
-- Note: amendment_documents.co_term_date already exists in V1_7; do NOT re-add it.
-- Manual non-cascading rollback: db/rollback/V1_36__revert_coterm_and_onetime_service_period_columns.sql

ALTER TABLE amendment_documents
    ADD COLUMN co_term_mode varchar(32),
    ADD COLUMN co_term_anchor_date date,
    ADD COLUMN co_term_anchor_agreement_id uuid,
    ADD COLUMN co_term_policy_version varchar(64),
    ADD COLUMN co_term_rate_policy varchar(32),
    ADD CONSTRAINT chk_amendment_documents_co_term_mode
        CHECK (co_term_mode IS NULL OR co_term_mode IN (
            'LATEST_END', 'EARLIEST_END', 'NONE', 'ALIGN_TO_AGREEMENT', 'ALIGN_TO_DATE'
        )),
    ADD CONSTRAINT chk_amendment_documents_co_term_rate_policy
        CHECK (co_term_rate_policy IS NULL OR co_term_rate_policy IN (
            'RATES_CARRY_FORWARD', 'BLENDED'
        ));

ALTER TABLE amendment_document_lines
    ADD COLUMN service_period_start date,
    ADD COLUMN service_period_end date,
    ADD CONSTRAINT chk_amendment_line_service_period_pair
        CHECK (
            (service_period_start IS NULL AND service_period_end IS NULL)
            OR (service_period_start IS NOT NULL AND service_period_end IS NOT NULL
                AND service_period_end >= service_period_start)
        ),
    ADD CONSTRAINT chk_amendment_line_early_service_period_onetime
        CHECK (
            service_period_start IS NULL
            OR service_period_start >= effective_from
            OR charge_type = 'ONE_TIME'
        );
