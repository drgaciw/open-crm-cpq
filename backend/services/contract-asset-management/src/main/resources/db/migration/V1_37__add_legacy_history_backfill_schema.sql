-- DRG-566 (DEC-022 / Wave 20 W20.3). Legacy amendment history backfill schema and SQL functions.
-- Strictly additive migration (no hardcoded SET search_path, matching CAM V1_29..V1_35).
-- Zero dependency on V1_36; zero edits to V1_8 ContractHeaderBackfill.
-- Manual non-cascading rollback: db/rollback/V1_37__revert_legacy_history_backfill_schema.sql
--
-- Flyway installs the four backfill functions and NEVER executes them automatically.
-- Marker: created_by = 'V1_37_HISTORY_BACKFILL' (strictly distinct from 'V1_8_HEADER_BACKFILL').

ALTER TABLE amendment_documents
    ALTER COLUMN lifecycle_change_id DROP NOT NULL,
    ALTER COLUMN lifecycle_change_revision DROP NOT NULL,
    ALTER COLUMN current_revision_no DROP NOT NULL;

ALTER TABLE amendment_documents
    ADD CONSTRAINT chk_amendment_documents_standard_required_fields CHECK (
        (evidence_class = 'LEGACY' AND document_kind IN ('ORIGINAL', 'BACKFILLED'))
        OR (
            lifecycle_change_id IS NOT NULL
            AND lifecycle_change_revision IS NOT NULL
            AND current_revision_no IS NOT NULL
        )
    );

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

CREATE OR REPLACE FUNCTION amendment_history_backfill_count(p_tenant_id uuid)
RETURNS bigint
LANGUAGE plpgsql
AS $hist$
DECLARE
    v_total bigint;
BEGIN
    IF p_tenant_id IS NULL THEN
        RAISE EXCEPTION 'authoritative tenant is required' USING ERRCODE = '23514';
    END IF;

    SELECT d.total_candidates
      INTO v_total
      FROM amendment_history_backfill_dry_run(p_tenant_id) d;

    RETURN COALESCE(v_total, 0);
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

CREATE OR REPLACE FUNCTION amendment_history_backfill_compensate(p_tenant_id uuid)
RETURNS bigint
LANGUAGE plpgsql
AS $hist$
DECLARE
    v_removed bigint := 0;
BEGIN
    IF p_tenant_id IS NULL THEN
        RAISE EXCEPTION 'authoritative tenant is required' USING ERRCODE = '23514';
    END IF;

    IF EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_document_revisions r ON r.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_application_units u ON u.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_document_lines l ON l.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_document_events e ON e.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_commercial_envelopes ce ON ce.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_operation_receipts op ON op.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN document_apply_ledger dal ON dal.document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) OR EXISTS (
        SELECT 1
          FROM amendment_documents d
          JOIN amendment_documents other
            ON other.supersedes_document_id = d.id
            OR other.superseded_by_document_id = d.id
            OR other.voids_document_id = d.id
         WHERE d.tenant_id = p_tenant_id
           AND d.created_by = 'V1_37_HISTORY_BACKFILL'
    ) THEN
        RAISE EXCEPTION 'history backfill refuses to compensate: referenced by another row'
            USING ERRCODE = '23514';
    END IF;

    DELETE FROM amendment_documents d
     WHERE d.tenant_id = p_tenant_id
       AND d.created_by = 'V1_37_HISTORY_BACKFILL';

    GET DIAGNOSTICS v_removed = ROW_COUNT;
    RETURN v_removed;
END;
$hist$;

COMMENT ON FUNCTION amendment_history_backfill_compensate(uuid) IS
    'Deletes only V1_37_HISTORY_BACKFILL amendment_documents for a tenant when unreferenced; leaves V1_8_HEADER_BACKFILL contracts and STANDARD documents untouched.';

REVOKE ALL ON FUNCTION amendment_history_backfill_dry_run(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION amendment_history_backfill_count(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION amendment_history_backfill_apply(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION amendment_history_backfill_compensate(uuid) FROM PUBLIC;
