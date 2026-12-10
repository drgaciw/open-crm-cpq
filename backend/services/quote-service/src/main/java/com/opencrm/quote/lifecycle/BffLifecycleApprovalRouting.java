package com.opencrm.quote.lifecycle;

import com.opencrm.quote.client.AmendmentEvaluateAndSubmitRequest;
import com.opencrm.quote.client.AmendmentEvaluateAndSubmitResponse;
import com.opencrm.quote.client.ApprovalRoutingClient;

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

    public BffLifecycleApprovalRouting(ApprovalRoutingClient routing) {
        this.routing = routing;
    }

    @Override
    public void submit(LifecycleChange change) {
        AmendmentEvaluateAndSubmitResponse result = routing.evaluateAndSubmitAmendment(
                AmendmentEvaluateAndSubmitRequest.builder()
                        .quoteId(continuationQuoteId(change))
                        .currencyCode(change.getCurrencyCode())
                        .build());
        change.setApprovalRef(result.getApprovalRef());
        change.setApprovalTier(result.getApprovalTier());
    }

    /**
     * G5-A handle for {@code approval_requests.quote_id}. Distinct from the lifecycle change id and
     * the contract id. Authoring the persisted continuation quote row is a follow-up; this id is
     * what the BFF sends so approval-routing can derive the tier from the quote.
     */
    static String continuationQuoteId(LifecycleChange change) {
        return "cq-" + change.getId().toString().replace("-", "");
    }
}
