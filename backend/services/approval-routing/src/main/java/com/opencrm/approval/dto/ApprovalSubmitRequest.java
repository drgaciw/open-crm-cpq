package com.opencrm.approval.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.opencrm.approval.domain.QuoteApprovalTier;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Create/submit payload for quote BFF → approval-routing (S2C-12 / Wave G3).
 * Internal to agents; agent-facing URLs remain under {@code /api/v1/quotes/{id}/approvals}.
 * DRG-980: only an allowlisted service identity may submit. The person who asked is {@link #actingUserId}, set by
 * quote-service from the verified user token it served, and {@link #quoteTenantId} is that quote's tenant. The
 * discount and margin figures are not read by the service.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApprovalSubmitRequest {

    @NotBlank(message = "quoteId is required")
    private String quoteId;

    @NotNull(message = "tier is required")
    private QuoteApprovalTier tier;

    /** Entra object id of the person who asked. Never a service actor. */
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1)
    private String actingUserId;

    /** The quote's tenant. Must equal the service token's {@code tid}, else 404. */
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1)
    private String quoteTenantId;

    /**
     * The deployed contract requires both. Only tokenless dev submissions can omit the pair.
     * ApprovalService.submit enforces the verified tenant and actor for every canonical write,
     * including the first use of an idempotency key.
     */
    @JsonIgnore
    @AssertTrue(message = "actingUserId and quoteTenantId must be supplied together")
    public boolean isIdentityComplete() {
        return (actingUserId == null && quoteTenantId == null)
                || (actingUserId != null && !actingUserId.isBlank()
                && quoteTenantId != null && !quoteTenantId.isBlank());
    }

    /** The asking person's {@code account_id} claim, when they are account-scoped. */
    private String actingAccountId;

    private String lineId;

    private String reason;

    private BigDecimal requestedDiscount;

    private BigDecimal marginDelta;

    private String currencyCode;
    private String pricingFingerprint;
    private Integer governingPeriod;

    /**
     * DRG-443 matrix hook: comma-separated tiers. Absent means the default chain for {@link #tier}.
     * Not a tenant and not an actor.
     */
    private String escalationPath;

    /** When the SLA window elapses. Absent means submitted-at plus the configured window. */
    private Instant slaDeadline;
}
