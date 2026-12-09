package com.opencrm.approval.dto;

/**
 * DRG-1007 pinned verification status values for {@code GET /api/v1/approvals/internal/verify}.
 */
public enum ApprovalRefVerificationStatus {
    VALID_APPROVED,
    NOT_FOUND,
    TENANT_MISMATCH,
    NOT_APPROVED,
    SUPERSEDED
}
