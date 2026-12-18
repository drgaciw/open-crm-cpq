package com.opencrm.approval.dto;

import com.opencrm.approval.domain.PolicyVerdict;
import com.opencrm.approval.pooling.PoolApprovalRouting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * {@code SubmitForApproval}. DRG-980: the caller is an allowlisted service; the requester is {@link #actingUserId}. {@code quoteTenantId} is the quote row's tenant, copied by
 * the quote BFF from the quote, and must match the caller's {@code tid}. The caller cannot select the approver.
 * BC-04 resolves matrix roles and pool requirements.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubmitForApprovalRequest {

    @NotBlank
    private String quoteId;

    @NotBlank
    private String quoteVersion;

    @NotNull
    private PolicyVerdict verdict;

    /** Entra object id of the person who asked, from quote-service. Never a service actor. */
    @NotBlank
    private String actingUserId;

    @NotBlank
    private String quoteTenantId;

    /** Optional server-derived account id of the quote (populated by quote-service from customerExternalId). */
    private String quoteAccountId;

    /** DRG-1025 (A3): Optional commercial policy version bound to the submission. */
    private String policyVersion;

    /** DRG-1025 (A3): Optional lifecycle revision bound to the submission. */
    private String lifecycleRevision;

    /** DRG-1025 (A3): Optional server-derived commercial calculation digest bound to the submission. */
    private String calculationDigest;

    /** DRG-1025 (A8): Optional serialized per-period breach snapshot for auditability. */
    private String evaluatedPeriodsJson;

    /** Active matrix to bind. When null, the tenant's single active matrix is used. */
    private Long matrixId;

    /** When set, the stored matrix version must match. This is not an approver tier. */
    private Integer matrixVersion;

    @Valid
    private List<PolicyBreachRequest> breaches;

    /** Optional facts from server-side repricing. Only BC-04 selects the required roles. */
    private PoolApprovalRouting.Facts poolFacts;
}
