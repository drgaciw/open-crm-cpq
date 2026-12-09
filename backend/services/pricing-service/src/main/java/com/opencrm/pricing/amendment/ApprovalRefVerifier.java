package com.opencrm.pricing.amendment;

/**
 * DRG-1007 fail-closed verification port for amendment price override approval references.
 *
 * <p>Backed in production by {@link RestApprovalRefVerifier}, which queries {@code approval-routing}
 * {@code GET /api/v1/approvals/internal/verify?ref={ref}&tenantId={tenantId}}. Implementations MUST
 * fail closed (never returning {@link Status#VALID_APPROVED} on transport failure, non-200 HTTP
 * response, unconfigured client, or tenant mismatch).</p>
 */
public interface ApprovalRefVerifier {

    ApprovalRefVerificationResult verify(String approvalRef, String tenantId);

    /** Pinned cross-service verification status enum (DEC-030) plus client fail-closed unavailable state. */
    enum Status {
        VALID_APPROVED,
        NOT_FOUND,
        TENANT_MISMATCH,
        NOT_APPROVED,
        SUPERSEDED,
        VERIFIER_UNAVAILABLE
    }

    /** Typed outcome returned by {@link #verify(String, String)}. */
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

        public static ApprovalRefVerificationResult unavailable() {
            return new ApprovalRefVerificationResult(false, Status.VERIFIER_UNAVAILABLE, null, null, null);
        }
    }
}
