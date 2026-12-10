package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Body for {@code POST /api/v1/amendment-approvals/evaluate-and-submit}.
 *
 * <p>The client never supplies a tier, line id, or OQ17 trigger. approval-routing derives those
 * from the persisted quote (OQ-560-5 G5-A / PR #1346).</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AmendmentEvaluateAndSubmitRequest {

    private String quoteId;
    /** Set by {@link ApprovalRoutingClient} from the signed-in person. */
    private String actingUserId;
    /** Set by {@link ApprovalRoutingClient} from the token tenant. */
    private String quoteTenantId;
    private String currencyCode;
}
