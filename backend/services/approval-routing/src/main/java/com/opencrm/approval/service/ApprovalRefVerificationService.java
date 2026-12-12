package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.dto.ApprovalRefVerificationDto;
import com.opencrm.approval.dto.ApprovalRefVerificationScope;
import com.opencrm.approval.dto.ApprovalRefVerificationStatus;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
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
        return verify(ref, tenantId, null, null);
    }

    /**
     * Scoped verification. When {@code expectedType} is given, the row's {@code approval_type} must equal it
     * ({@link ApprovalRefVerificationStatus#WRONG_TYPE} otherwise, including an unknown type name). When
     * {@code expectedQuoteIds} is given, the row's {@code quote_id} must equal one of them, ignoring case
     * ({@link ApprovalRefVerificationStatus#QUOTE_MISMATCH} otherwise, including a list of blanks only). Both scope
     * checks run after the tenant check, so a cross-tenant row still answers TENANT_MISMATCH without metadata.
     */
    @Transactional(readOnly = true)
    public ApprovalRefVerificationDto verify(String ref, String tenantId, String expectedType,
                                             Collection<String> expectedQuoteIds) {
        return verify(ref, tenantId, expectedType, expectedQuoteIds, null);
    }

    /**
     * DRG-1025 (A3) digest- and scope-bound verification. Runs after tenant, type, and quote checks:
     * any non-blank field in {@code bindingScope} ({@code accountId}, {@code quoteVersion},
     * {@code lifecycleRevision}, {@code policyVersion}, {@code calculationDigest}) must match the stored
     * approval row; missing or drifted values fail closed with {@link ApprovalRefVerificationStatus#BINDING_MISMATCH}.
     */
    @Transactional(readOnly = true)
    public ApprovalRefVerificationDto verify(String ref, String tenantId, String expectedType,
                                             Collection<String> expectedQuoteIds,
                                             ApprovalRefVerificationScope bindingScope) {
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

        String typeName = trimToNull(expectedType);
        if (typeName != null && !typeMatches(entity.getApprovalType(), typeName)) {
            return new ApprovalRefVerificationDto(
                    false,
                    ApprovalRefVerificationStatus.WRONG_TYPE,
                    entity.getId(),
                    entity.getStatus(),
                    entityTenant);
        }
        if (expectedQuoteIds != null && !expectedQuoteIds.isEmpty()
                && !quoteMatches(entity.getQuoteId(), expectedQuoteIds)) {
            return new ApprovalRefVerificationDto(
                    false,
                    ApprovalRefVerificationStatus.QUOTE_MISMATCH,
                    entity.getId(),
                    entity.getStatus(),
                    entityTenant);
        }
        if (bindingScope != null && !bindingScope.isEmpty() && !bindingMatches(entity, bindingScope)) {
            return new ApprovalRefVerificationDto(
                    false,
                    ApprovalRefVerificationStatus.BINDING_MISMATCH,
                    entity.getId(),
                    entity.getStatus(),
                    entityTenant);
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

    private static boolean bindingMatches(ApprovalRequest entity, ApprovalRefVerificationScope scope) {
        if (!matchesWhenRequested(scope.accountId(), entity.getAccountId())) {
            return false;
        }
        if (!matchesWhenRequested(scope.quoteVersion(), entity.getQuoteVersion())) {
            return false;
        }
        if (!matchesWhenRequested(scope.lifecycleRevision(), entity.getLifecycleRevision())) {
            return false;
        }
        if (!matchesWhenRequested(scope.policyVersion(), entity.getPolicyVersion())) {
            return false;
        }
        String storedDigest = trimToNull(entity.getCalculationDigest());
        if (storedDigest == null) {
            storedDigest = trimToNull(entity.getPricingFingerprint());
        }
        return matchesWhenRequested(scope.calculationDigest(), storedDigest);
    }

    private static boolean matchesWhenRequested(String expectedRaw, String actualRaw) {
        String expected = trimToNull(expectedRaw);
        if (expected == null) {
            return true;
        }
        String actual = trimToNull(actualRaw);
        return actual != null && expected.equals(actual);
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

    private static boolean typeMatches(ApprovalType actual, String expectedName) {
        try {
            return actual == ApprovalType.valueOf(expectedName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static boolean quoteMatches(String actualQuoteId, Collection<String> expectedQuoteIds) {
        String actual = trimToNull(actualQuoteId);
        if (actual == null) {
            return false;
        }
        return expectedQuoteIds.stream()
                .filter(Objects::nonNull)
                .map(ApprovalRefVerificationService::trimToNull)
                .filter(Objects::nonNull)
                .anyMatch(actual::equalsIgnoreCase);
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
