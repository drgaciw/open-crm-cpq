package com.opencrm.approval.dto;

/**
 * DRG-1025 (A3): Optional server-derived commercial binding scope checked by
 * {@code GET /api/v1/approvals/internal/verify}. Any non-blank field supplied here must match the
 * stored {@code ApprovalRequest} exactly; missing or mismatched stored values fail closed with
 * {@link ApprovalRefVerificationStatus#BINDING_MISMATCH}.
 */
public record ApprovalRefVerificationScope(
        String accountId,
        String quoteVersion,
        String lifecycleRevision,
        String policyVersion,
        String calculationDigest) {

    public boolean isEmpty() {
        return trimToNull(accountId) == null
                && trimToNull(quoteVersion) == null
                && trimToNull(lifecycleRevision) == null
                && trimToNull(policyVersion) == null
                && trimToNull(calculationDigest) == null;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
