package com.opencrm.approval.dto;

/**
 * DRG-1007 pinned verification status values for {@code GET /api/v1/approvals/internal/verify}.
 */
public enum ApprovalRefVerificationStatus {
    VALID_APPROVED,
    NOT_FOUND,
    TENANT_MISMATCH,
    NOT_APPROVED,
    SUPERSEDED,
    /** Same-tenant row whose {@code approval_type} is not the type the caller expects (or the expected type is unknown). */
    WRONG_TYPE,
    /** Same-tenant row whose {@code quote_id} matches none of the caller's quote identifiers. */
    QUOTE_MISMATCH,
    /**
     * DRG-1025 (A3): Same-tenant row whose server-derived commercial binding
     * ({@code accountId}, {@code quoteVersion}, {@code lifecycleRevision}, {@code policyVersion},
     * or {@code calculationDigest}) does not match the requested scope.
     */
    BINDING_MISMATCH
}
