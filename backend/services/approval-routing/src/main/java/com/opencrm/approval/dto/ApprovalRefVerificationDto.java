package com.opencrm.approval.dto;

import com.opencrm.approval.domain.ApprovalStatus;

/**
 * DRG-1007 pinned response payload for {@code GET /api/v1/approvals/internal/verify}.
 * Cross-tenant mismatches ({@link ApprovalRefVerificationStatus#TENANT_MISMATCH}) and missing references
 * ({@link ApprovalRefVerificationStatus#NOT_FOUND}) always return null {@code approvalId},
 * {@code approvalStatus}, and {@code tenantId} so no cross-tenant metadata is leaked.
 */
public record ApprovalRefVerificationDto(
        boolean valid,
        ApprovalRefVerificationStatus status,
        Long approvalId,
        ApprovalStatus approvalStatus,
        String tenantId) {

    public static ApprovalRefVerificationDto notFound() {
        return new ApprovalRefVerificationDto(false, ApprovalRefVerificationStatus.NOT_FOUND, null, null, null);
    }

    public static ApprovalRefVerificationDto tenantMismatch() {
        return new ApprovalRefVerificationDto(false, ApprovalRefVerificationStatus.TENANT_MISMATCH, null, null, null);
    }
}
