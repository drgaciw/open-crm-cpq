package com.opencrm.pricing.amendment;

/**
 * DRG-1007 / DRG-1031 (AC-AM-5) fail-closed verification port for amendment price override approval references.
 *
 * <p>Backed in production by {@link RestApprovalRefVerifier}, which queries {@code approval-routing}
 * {@code GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}} (with optional {@code quoteId},
 * {@code revision}, and {@code pricingDigest} binding parameters). Implementations MUST fail closed (never
 * returning {@link Status#VALID_APPROVED} on transport failure, non-200 HTTP response, unconfigured client,
 * tenant mismatch, or digest/revision binding mismatch).</p>
 */
public interface ApprovalRefVerifier {

    ApprovalRefVerificationResult verify(String approvalRef, String tenantId);

    /**
     * DRG-1031 (AC-AM-5) digest-bound overload verifying optional {@code quoteId}, {@code revision},
     * and {@code pricingDigest}. Defaults to {@link #verify(String, String)} for backward compatibility.
     */
    default ApprovalRefVerificationResult verify(
            String approvalRef,
            String tenantId,
            String quoteId,
            Integer revision,
            String pricingDigest) {
        return verify(approvalRef, tenantId);
    }

    /** Pinned cross-service verification status enum (DEC-030) plus binding & client fail-closed states. */
    enum Status {
        VALID_APPROVED,
        NOT_FOUND,
        TENANT_MISMATCH,
        NOT_APPROVED,
        SUPERSEDED,
        BINDING_MISMATCH,
        VERIFIER_UNAVAILABLE
    }

    /** Typed outcome returned by {@link #verify(String, String)} and digest-bound overloads. */
    record ApprovalRefVerificationResult(
            boolean valid,
            Status status,
            Long approvalId,
            String approvalStatus,
            String tenantId,
            String quoteId,
            Integer revision,
            String pricingDigest
    ) {
        /** Backward-compatible 5-arg constructor preserving existing callers and tests. */
        public ApprovalRefVerificationResult(
                boolean valid,
                Status status,
                Long approvalId,
                String approvalStatus,
                String tenantId) {
            this(valid, status, approvalId, approvalStatus, tenantId, null, null, null);
        }

        public boolean isValidApproved() {
            return valid && status == Status.VALID_APPROVED;
        }

        public static ApprovalRefVerificationResult validApproved(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(true, Status.VALID_APPROVED, approvalId, "APPROVED", tenantId);
        }

        public static ApprovalRefVerificationResult validApproved(
                Long approvalId, String tenantId, String quoteId, Integer revision, String pricingDigest) {
            return new ApprovalRefVerificationResult(
                    true, Status.VALID_APPROVED, approvalId, "APPROVED", tenantId, quoteId, revision, pricingDigest);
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

        public static ApprovalRefVerificationResult bindingMismatch(Long approvalId, String tenantId) {
            return new ApprovalRefVerificationResult(false, Status.BINDING_MISMATCH, approvalId, "APPROVED", tenantId);
        }

        public static ApprovalRefVerificationResult unavailable() {
            return new ApprovalRefVerificationResult(false, Status.VERIFIER_UNAVAILABLE, null, null, null);
        }
    }
}
