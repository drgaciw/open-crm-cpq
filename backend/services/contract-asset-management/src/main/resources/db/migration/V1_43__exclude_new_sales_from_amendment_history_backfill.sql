-- DRG-566 forward fix: amendment-history backfill must exclude NEW sales.
--
-- V1_37 is landed and immutable (Flyway checksums include comments), so this forward migration
-- replaces only the two selection-bearing functions. amendment_history_backfill_count delegates
-- to dry-run and inherits the filter; compensate remains unchanged.
-- NEW ledger rows are original sales, not amendment history; including them would backfill
-- synthetic amendment documents for every sale. The filter is the sole behavioral change.

CREATE OR REPLACE FUNCTION amendment_history_backfill_dry_run(p_tenant_id uuid)
RETURNS TABLE (
    original_candidates bigint,
    backfilled_candidates bigint,
    total_candidates bigint
)
LANGUAGE plpgsql
AS $hist$
DECLARE
    v_original bigint;
    v_backfilled bigint;
BEGIN
    IF p_tenant_id IS NULL THEN
        RAISE EXCEPTION 'authoritative tenant is required' USING ERRCODE = '23514';
    END IF;

    SELECT count(*)
      INTO v_original
      FROM contracts c
     WHERE c.tenant_id = p_tenant_id
       AND NOT EXISTS (
           SELECT 1
             FROM amendment_documents d
            WHERE d.contract_id = c.id
              AND (d.document_kind = 'ORIGINAL' OR d.amendment_seq = 0)
       );

    SELECT count(*)
      INTO v_backfilled
      FROM applied_quote_acceptances aqa
      JOIN subscriptions s
        ON s.id = aqa.subscription_id
      JOIN contracts c
        ON c.id = s.contract_id
     WHERE NOT aqa.is_deleted
       AND NOT s.is_deleted
       AND aqa.operation <> 'NEW'
       AND c.tenant_id = p_tenant_id
       AND NOT EXISTS (
           SELECT 1
             FROM amendment_documents d
            WHERE d.tenant_id = p_tenant_id
              AND d.request_identifier = aqa.accepted_quote_id
       );

    RETURN QUERY SELECT v_original, v_backfilled, v_original + v_backfilled;
END;
$hist$;

CREATE OR REPLACE FUNCTION amendment_history_backfill_apply(p_tenant_id uuid)
RETURNS bigint
LANGUAGE plpgsql
AS $hist$
DECLARE
    v_original_inserted bigint := 0;
    v_backfilled_inserted bigint := 0;
BEGIN
    IF p_tenant_id IS NULL THEN
        RAISE EXCEPTION 'authoritative tenant is required' USING ERRCODE = '23514';
    END IF;

    INSERT INTO amendment_documents (
        tenant_id,
        contract_id,
        lifecycle_change_id,
        lifecycle_change_revision,
        intent,
        initiation_trigger,
        request_identifier,
        provisional_number,
        amendment_seq,
        amendment_number,
        document_kind,
        status,
        current_revision_no,
        signature_policy,
        action_date,
        contract_effective_date,
        currency_code,
        tcv_delta,
        arr_delta,
        one_time_total,
        credit_total,
        content_digest,
        evidence_class,
        created_by
    )
    SELECT
        c.tenant_id,
        c.id,
        NULL,
        NULL,
        'AMEND',
        'API',
        NULL,
        left(c.contract_number, 123) || '-ORIG',
        0,
        left(c.contract_number, 126) || '-0',
        'ORIGINAL',
        'APPLIED',
        NULL,
        'NOT_REQUIRED',
        c.start_date,
        c.start_date,
        COALESCE(
            (
                SELECT s.currency_code
                  FROM subscriptions s
                 WHERE s.contract_id = c.id
                   AND NOT s.is_deleted
                   AND s.currency_code ~ '^[A-Z]{3}$'
                 ORDER BY s.id ASC
                 LIMIT 1
            ),
            'USD'
        ),
        NULL,
        NULL,
        NULL,
        NULL,
        NULL,
        'LEGACY',
        'V1_37_HISTORY_BACKFILL'
      FROM contracts c
     WHERE c.tenant_id = p_tenant_id
       AND NOT EXISTS (
           SELECT 1
             FROM amendment_documents d
            WHERE d.contract_id = c.id
              AND (d.document_kind = 'ORIGINAL' OR d.amendment_seq = 0)
       )
    ON CONFLICT (contract_id, amendment_seq) DO NOTHING;

    GET DIAGNOSTICS v_original_inserted = ROW_COUNT;

    INSERT INTO amendment_documents (
        tenant_id,
        contract_id,
        lifecycle_change_id,
        lifecycle_change_revision,
        intent,
        initiation_trigger,
        request_identifier,
        provisional_number,
        amendment_seq,
        amendment_number,
        document_kind,
        status,
        current_revision_no,
        signature_policy,
        action_date,
        contract_effective_date,
        currency_code,
        tcv_delta,
        arr_delta,
        one_time_total,
        credit_total,
        content_digest,
        evidence_class,
        created_by
    )
    SELECT
        c.tenant_id,
        c.id,
        NULL,
        NULL,
        'AMEND',
        'API',
        aqa.accepted_quote_id,
        'BF-' || left(aqa.uuid, 36),
        NULL,
        NULL,
        'BACKFILLED',
        'APPLIED',
        NULL,
        'NOT_REQUIRED',
        COALESCE(aqa.created_at::date, c.start_date),
        COALESCE(aqa.created_at::date, c.start_date),
        CASE
            WHEN s.currency_code ~ '^[A-Z]{3}$' THEN s.currency_code
            ELSE 'USD'
        END,
        NULL,
        NULL,
        NULL,
        NULL,
        NULL,
        'LEGACY',
        'V1_37_HISTORY_BACKFILL'
      FROM applied_quote_acceptances aqa
      JOIN subscriptions s
        ON s.id = aqa.subscription_id
      JOIN contracts c
        ON c.id = s.contract_id
     WHERE NOT aqa.is_deleted
       AND NOT s.is_deleted
       AND aqa.operation <> 'NEW'
       AND c.tenant_id = p_tenant_id
       AND NOT EXISTS (
           SELECT 1
             FROM amendment_documents d
            WHERE d.tenant_id = p_tenant_id
              AND d.request_identifier = aqa.accepted_quote_id
       )
    ON CONFLICT (tenant_id, request_identifier) WHERE request_identifier IS NOT NULL DO NOTHING;

    GET DIAGNOSTICS v_backfilled_inserted = ROW_COUNT;

    RETURN v_original_inserted + v_backfilled_inserted;
END;
$hist$;

REVOKE ALL ON FUNCTION amendment_history_backfill_dry_run(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION amendment_history_backfill_apply(uuid) FROM PUBLIC;
