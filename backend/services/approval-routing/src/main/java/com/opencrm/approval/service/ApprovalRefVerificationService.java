package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * DRG-1007 internal approval reference verifier consumed by {@code pricing-service} and
 * {@code contract-asset-management}. Lookup checks exact {@code uuid} first, then numeric {@code id}
 * (accepting optional {@code APR-} prefix). Enforces strict tenant match and fails closed without
 * leaking cross-tenant fields.
 */
@Service
@RequiredArgsConstructor
public class ApprovalRefVerificationService {

    private static final String APR_PREFIX = "APR-";

    private final ApprovalRequestRepository repository;

    @Transactional(readOnly = true)
    public ApprovalRefVerificationDto verify(String ref, String tenantId) {
        String rawRef = trimToNull(ref);
        if (rawRef == null) {
            return ApprovalRefVerificationDto.notFound();
        }
        Optional<ApprovalRequest> found = lookupByRef(rawRef);
        if (found.isEmpty()) {
            return ApprovalRefVerificationDto.notFound();
        }
        ApprovalRequest entity = found.get();

        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant()) {
            return ApprovalRefVerificationDto.tenantMismatch();
        }
        String entityTenant = trimToNull(entity.getTenantId());
        String requestedTenant = trimToNull(tenantId);
        if (entityTenant == null || requestedTenant == null || !entityTenant.equals(requestedTenant)) {
            return ApprovalRefVerificationDto.tenantMismatch();
        }
        if (scope.enforced() && !scope.tenantId().equals(entityTenant)) {
            return ApprovalRefVerificationDto.tenantMismatch();
        }

        if (entity.getStatus() == ApprovalStatus.SUPERSEDED || entity.getSupersededBy() != null) {
            return new ApprovalRefVerificationDto(
                    false,
                    ApprovalRefVerificationStatus.SUPERSEDED,
                    entity.getId(),
                    entity.getStatus(),
                    entityTenant);
        }
        if (entity.getStatus() != ApprovalStatus.APPROVED) {
            return new ApprovalRefVerificationDto(
                    false,
                    ApprovalRefVerificationStatus.NOT_APPROVED,
                    entity.getId(),
                    entity.getStatus(),
                    entityTenant);
        }
        return new ApprovalRefVerificationDto(
                true,
                ApprovalRefVerificationStatus.VALID_APPROVED,
                entity.getId(),
                entity.getStatus(),
                entityTenant);
    }

    private Optional<ApprovalRequest> lookupByRef(String rawRef) {
        Optional<ApprovalRequest> byUuid = repository.findByUuidAndDeletedFalse(rawRef);
        if (byUuid.isPresent()) {
            return byUuid;
        }
        String numericPart = rawRef.regionMatches(true, 0, APR_PREFIX, 0, APR_PREFIX.length())
                ? rawRef.substring(APR_PREFIX.length())
                : rawRef;
        if (numericPart.isEmpty() || !isAllAsciiDigits(numericPart)) {
            return Optional.empty();
        }
        try {
            long id = Long.parseLong(numericPart);
            if (id <= 0L) {
                return Optional.empty();
            }
            return repository.findByIdAndDeletedFalse(id);
        } catch (NumberFormatException ex) {
            return Optional.empty();
        }
    }

    private static boolean isAllAsciiDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
