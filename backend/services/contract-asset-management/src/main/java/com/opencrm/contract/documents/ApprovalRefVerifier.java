package com.opencrm.contract.documents;

import java.util.Collection;

/**
 * DRG-1007 fail-closed verification port for amendment document approval references.
 *
 * <p>Backed in production by {@link RestApprovalRefVerifier}, which queries {@code approval-routing}
 * {@code GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}[&type={type}][&quoteId={id}...]}.
 * Implementations MUST
 * fail closed (never returning {@link Status#VALID_APPROVED} on transport failure, non-200 HTTP
 * response, unconfigured client, or tenant mismatch).</p>
 */
public interface ApprovalRefVerifier {

    /** Unscoped verification: same tenant, APPROVED, not superseded. */
    default ApprovalRefVerificationResult verify(String approvalRef, String tenantId) {
        return verify(approvalRef, tenantId, null, null);
    }

    /**
     * Scoped verification (OQ-560-5 G5-A). A non-null {@code expectedApprovalType} requires that approval type
     * ({@link Status#WRONG_TYPE} otherwise); a non-empty {@code expectedQuoteIds} requires the approval row's
     * {@code quote_id} to equal one of them ({@link Status#QUOTE_MISMATCH} otherwise).
     */
    ApprovalRefVerificationResult verify(String approvalRef, String tenantId, String expectedApprovalType,
                                         Collection<String> expectedQuoteIds);

    /** Pinned cross-service verification status enum (DEC-030) plus client fail-closed unavailable state. */
    enum Status {
        VALID_APPROVED,
        NOT_FOUND,
        TENANT_MISMATCH,
        NOT_APPROVED,
        SUPERSEDED,
        WRONG_TYPE,
        QUOTE_MISMATCH,
        VERIFIER_UNAVAILABLE
    }

    /** Typed outcome returned by {@link #verify(String, String, String, Collection)}. */
    record ApprovalRefVerificationResult(
            boolean valid,
            Status status,
            Long approvalId,
            String approvalStatus,
            String tenantId
    ) {
        public boolean isValidApproved() {
            return valid && status == Status.VALID_APPROVED;
        }

        public static ApprovalRefVerificationResult validApproved(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(true, Status.VALID_APPROVED, approvalId, "APPROVED", tenantId);
        }

        public static ApprovalRefVerificationResult notFound() {
            return new ApprovalRefVerificationResult(false, Status.NOT_FOUND, null, null, null);
        }

        public static ApprovalRefVerificationResult tenantMismatch() {
            return new ApprovalRefVerificationResult(false, Status.TENANT_MISMATCH, null, null, null);
        }

        public static ApprovalRefVerificationResult notApproved(Long approvalId, String approvalStatus, String tenantId) {
            return new ApprovalRefVerificationResult(false, Status.NOT_APPROVED, approvalId, approvalStatus, tenantId);
        }

        public static ApprovalRefVerificationResult superseded(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(false, Status.SUPERSEDED, approvalId, "SUPERSEDED", tenantId);
        }

        public static ApprovalRefVerificationResult wrongType(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(false, Status.WRONG_TYPE, approvalId, null, tenantId);
        }

        public static ApprovalRefVerificationResult quoteMismatch(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(false, Status.QUOTE_MISMATCH, approvalId, null, tenantId);
        }

        public static ApprovalRefVerificationResult unavailable() {
            return new ApprovalRefVerificationResult(false, Status.VERIFIER_UNAVAILABLE, null, null, null);
        }
    }
}
