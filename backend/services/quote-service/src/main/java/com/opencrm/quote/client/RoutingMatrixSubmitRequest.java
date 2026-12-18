package com.opencrm.quote.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

/**
 * Body for approval-routing {@code POST /api/v1/approvals/matrix-submissions}.
 * The quote BFF copies {@code quoteTenantId} from the quote row. DRG-980: the client adds the acting user; the call carries quote-service's own token.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoutingMatrixSubmitRequest {

    private String quoteId;
    private String quoteVersion;
    private String verdict;
    private String quoteTenantId;
    /** DRG-1009: server-derived account id copied by the quote BFF from {@code quote.getCustomerExternalId()}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String quoteAccountId;
    /** DRG-1025: server-derived commercial dependency digest forwarded by the quote BFF. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String calculationDigest;
    /** DRG-1025: server-derived commercial policy version forwarded by the quote BFF. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer policyVersion;
    /** DRG-980: set by {@code ApprovalRoutingClient} from the signed-in person. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String actingUserId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long matrixId;
    private List<Breach> breaches;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private PoolFacts poolFacts;

    /** Only from a fresh, validated server snapshot. Never copied from the seller's submission. */
    public record PoolFacts(String pricingState, String pricingTier, List<String> reasons) {}

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Breach {
        private String breachType;
        private BigDecimal actual;
        private BigDecimal limit;
        private BigDecimal amount;
        private String clauseCode;
    }
}
