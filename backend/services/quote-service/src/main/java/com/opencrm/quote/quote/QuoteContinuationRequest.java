package com.opencrm.quote.quote;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
public class QuoteContinuationRequest {
    public enum Operation { AMENDMENT, EXPANSION, RENEWAL, EXTENSION }

    /**
     * Renewal line source. Absent keeps the single accepted source line (or empty draft when
     * {@link #renewalCreationMode} is {@link RenewalCreationMode#START_FROM_SCRATCH}).
     */
    public enum RenewalSourceMode { FROM_ACTIVE_ASSETS }

    @NotNull private Operation operation;
    @NotBlank private String targetSubscriptionNumber;
    /** Required unless {@link #renewalSourceMode} is {@link RenewalSourceMode#FROM_ACTIVE_ASSETS}. */
    private String sourceSubscriptionLineUuid;
    @NotNull @PositiveOrZero private Long observedRevision;
    @NotBlank private String customerExternalId;
    @NotBlank private String currency;
    /** Required unless lines are taken from active assets. */
    @Positive private Integer quantity;
    private LocalDate effectiveDate;
    @Positive private Integer termMonths;
    @DecimalMin("0") @DecimalMax("100") private BigDecimal upliftPercent;
    private String name;

    /** Set by the caller on {@code POST /api/v1/quotes/continuations}. */
    private RenewalSourceMode renewalSourceMode;

    /** Narrows from-active-assets to one contract line. Absent uses every active asset on the target subscription. */
    private String contractLineId;

    /**
     * CAM renewal-policy account scope. Used when {@code customerExternalId} is not a UUID.
     * Asset reads still key on the subscription customer id.
     */
    private UUID renewalPolicyAccountId;

    /** Optional CAM renewal-policy agreement scope. */
    private UUID renewalPolicyAgreementId;

    /** Server-recorded asset ids. Callers do not choose the lines by sending this. */
    private List<String> renewalAssetIds;

    /** Optional DRG-536 multi-line continuation items; when absent/empty, legacy single-line fields apply. */
    @Valid
    private List<ContinuationLineItemRequest> lines;

    /** Optional DRG-593 renewal creation mode; defaults to {@link RenewalCreationMode#AUTO_GENERATE} when absent. */
    private RenewalCreationMode renewalCreationMode;

    /** Optional DRG-593 prior-term usage context; defaults to opt-out and excluded from pricing snapshot. */
    @Valid
    private PriorTermUsageContext priorTermUsageContext;

    /** Explicit guard for automated kickoff flows; rep-only modes refuse when true. */
    private Boolean systemInitiated;

    @JsonIgnore
    public boolean isMultiLine() {
        return lines != null && !lines.isEmpty();
    }

    @JsonIgnore
    public RenewalCreationMode effectiveRenewalCreationMode() {
        return RenewalCreationMode.effective(renewalCreationMode);
    }

    @JsonIgnore
    public boolean isStartFromScratch() {
        return renewalCreationMode == RenewalCreationMode.START_FROM_SCRATCH;
    }

    @JsonIgnore
    @AssertTrue(message = "A continuation needs a source line and a positive quantity")
    public boolean continuationIdentitiesPresent() {
        if (renewalSourceMode == RenewalSourceMode.FROM_ACTIVE_ASSETS
                || isMultiLine()
                || (operation == Operation.RENEWAL && renewalCreationMode == RenewalCreationMode.START_FROM_SCRATCH)) {
            return true;
        }
        return sourceSubscriptionLineUuid != null && !sourceSubscriptionLineUuid.isBlank()
                && quantity != null && quantity > 0;
    }
}
