package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Payload for approval-routing {@code POST /api/v1/approvals} (G3). DRG-980: it is sent with quote-service's own token, and
 * names the person who asked ({@code actingUserId}), the quote's tenant and their account, all set by the client.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoutingApprovalSubmitRequest {

    @com.fasterxml.jackson.annotation.JsonIgnore
    private String idempotencyKey;

    private String quoteId;
    /** DRG-980: set by {@code ApprovalRoutingClient} from the signed-in person, never by a caller of the BFF. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String actingUserId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String quoteTenantId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String actingAccountId;
    /** Quote BFF tier name: DEAL_DESK, SALES_VP, CFO. */
    private String tier;
    private String reason;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String pricingFingerprint;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer governingPeriod;
    /** DRG-1025: server-derived quote version, commercial dependency digest, and policy version. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String quoteVersion;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String calculationDigest;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer policyVersion;
}
