package com.opencrm.quote.lifecycle;

import com.opencrm.quote.client.AmendmentEvaluateAndSubmitRequest;
import com.opencrm.quote.client.AmendmentEvaluateAndSubmitResponse;
import com.opencrm.quote.client.ApprovalRoutingClient;
import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * DRG-560 H2 / DRG-936: lifecycle submit creates the canonical approval-routing row through the
 * quote-service BFF ({@code POST /api/v1/amendment-approvals/evaluate-and-submit}).
 *
 * <p>OQ-560-5 G5-A: {@code quote_id} is a continuation-quote handle, never the lifecycle change id
 * or the contract id; {@code line_id} is omitted (whole document); the tier is derived by
 * approval-routing. The client never supplies a tier or OQ17 trigger.</p>
 */
public class BffLifecycleApprovalRouting implements LifecycleApprovalRouting {

    private final ApprovalRoutingClient routing;

    private final JdbcTemplate db;

    public BffLifecycleApprovalRouting(ApprovalRoutingClient routing, JdbcTemplate db) {
        this.db = db;
        this.routing = routing;
    }

    @Override
    public void submit(LifecycleChange change) {
        AmendmentEvaluateAndSubmitResponse result = routing.evaluateAndSubmitAmendment(
                AmendmentEvaluateAndSubmitRequest.builder()
                        .quoteId(continuationQuoteId(change))
                        .currencyCode(change.getCurrencyCode())
                        .build());
        if (result.isApprovalRequired() && (result.getApprovalRef() == null || result.getApprovalRef().isBlank()
                || result.getApprovalTier() == null || result.getApprovalTier().isBlank())) {
            throw new BusinessException("Routing returned incomplete approval evidence; retry submission",
                    HttpStatus.BAD_GATEWAY, "LIFECYCLE_APPROVAL_EVIDENCE_MISSING");
        }
        change.setApprovalRef(result.getApprovalRef());
        change.setApprovalTier(result.getApprovalTier());
    }

    // submit reserves the next version before calling this adapter. Keep the quote locked
    // until the local transition commits; never author a quote or infer one by account.
    String continuationQuoteId(LifecycleChange change) {
        var numbers = db.queryForList("""
                SELECT q.quote_number FROM lifecycle_changes c
                JOIN quotes q ON q.id = c.continuation_quote_id AND q.tenant_id = c.tid
                WHERE c.id = ? AND c.tid = ? AND c.version = ? AND c.status = 'PRICED'
                  AND c.bound_priced_version = c.version - 1 AND c.bound_revision = c.revision
                  AND q.version = c.bound_quote_version AND q.currency = c.currency_code
                  AND q.customer_external_id = c.bound_customer_id
                  AND q.commercial_dependency_digest = c.bound_commercial_digest
                  AND NOT q.is_deleted AND NOT q.price_stale AND NOT q.ramp_schedule_stale
                  AND q.status IN ('DRAFT', 'PENDING_APPROVAL')
                  AND q.continuation_request_json IS NOT NULL
                  AND ((c.intent = 'AMEND' AND q.continuation_operation = 'AMENDMENT')
                    OR (c.intent = 'RENEW' AND q.continuation_operation = 'RENEWAL'))
                FOR SHARE OF q
                """, String.class, change.getId(), change.getTid(), change.getVersion());
        if (numbers.size() != 1 || !numbers.getFirst().matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BusinessException("Link a current verified continuation quote and retry submission",
                    HttpStatus.SERVICE_UNAVAILABLE, "CONTINUATION_QUOTE_REQUIRED");
        }
        return numbers.getFirst();
    }
}
