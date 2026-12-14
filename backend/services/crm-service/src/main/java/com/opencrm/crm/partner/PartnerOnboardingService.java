package com.opencrm.crm.partner;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.partner.PartnerOnboardingDtos.AssignPartnerScopeRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.OnboardPartnerRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccessCheckResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountScopeResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerOnboardedEvent;
import com.opencrm.crm.partner.PartnerOnboardingDtos.UpdatePartnerStatusRequest;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-496 / BC-16-01 Partner Onboarding & Partner Quoting Access service.
 *
 * <p>Manages tenant-scoped partner onboarding, lifecycle transitions, explicit customer-account and
 * price-list scoping, and fail-closed partner visibility guards.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class PartnerOnboardingService {

    public static final String AUTHENTICATION_REQUIRED = "AUTHENTICATION_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String INVALID_PARTNER_REQUEST = "INVALID_PARTNER_REQUEST";
    public static final String PARTNER_ALREADY_ONBOARDED = "PARTNER_ALREADY_ONBOARDED";
    public static final String PARTNER_SCOPE_ALREADY_ASSIGNED = "PARTNER_SCOPE_ALREADY_ASSIGNED";
    public static final String INVALID_PARTNER_STATUS_TRANSITION = "INVALID_PARTNER_STATUS_TRANSITION";
    public static final String PARTNER_ACCESS_DENIED = "PARTNER_ACCESS_DENIED";
    public static final String PARTNER_NOT_ACTIVE = "PARTNER_NOT_ACTIVE";
    public static final String PARTNER_ACCOUNT_OUT_OF_SCOPE = "PARTNER_ACCOUNT_OUT_OF_SCOPE";
    public static final String PARTNER_PRICE_LIST_OUT_OF_SCOPE = "PARTNER_PRICE_LIST_OUT_OF_SCOPE";

    private static final String DEFAULT_PARTNER_ROLE = "PARTNER_QUOTER";

    private final PartnerAccountRepository partnerRepository;
    private final PartnerAccountScopeRepository scopeRepository;
    private final PartnerAccountLookup accountLookup;
    private final PartnerOnboardingEventPublisher eventPublisher;
    private final Clock clock;

    public PartnerAccountResponse onboardPartner(OnboardPartnerRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        if (request == null || request.organizationId() == null) {
            throw new BusinessException("organizationId is required",
                    HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
        }
        String partnerName = requireNonBlank(request.partnerName(), "partnerName", 255);
        String tier = requireNonBlank(request.tier(), "tier", 64).toUpperCase(Locale.ROOT);
        String assignedPricebookId = optionalBounded(request.assignedPricebookId(), "assignedPricebookId", 128);
        String partnerRole = optionalBounded(request.partnerRole(), "partnerRole", 64);
        if (partnerRole == null) {
            partnerRole = DEFAULT_PARTNER_ROLE;
        }
        PartnerStatus initialStatus = request.status() != null ? request.status() : PartnerStatus.ACTIVE;

        if (!accountLookup.existsActiveOrganization(request.organizationId())) {
            throw new ResourceNotFoundException("Organization", request.organizationId());
        }
        if (partnerRepository.existsByTenantIdAndOrganizationId(actor.tenantId(), request.organizationId())) {
            throw new BusinessException(
                    "Organization is already onboarded as a partner in this tenant",
                    HttpStatus.CONFLICT,
                    PARTNER_ALREADY_ONBOARDED);
        }

        List<AssignPartnerScopeRequest> requestedScopes = request.scopedAccounts() == null
                ? List.of()
                : request.scopedAccounts();
        Set<Long> seenCustomerOrgIds = new LinkedHashSet<>();
        for (AssignPartnerScopeRequest scopeReq : requestedScopes) {
            if (scopeReq == null || scopeReq.customerOrganizationId() == null) {
                throw new BusinessException("customerOrganizationId is required for each partner scope",
                        HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
            }
            if (!seenCustomerOrgIds.add(scopeReq.customerOrganizationId())) {
                throw new BusinessException(
                        "Duplicate customerOrganizationId in scopedAccounts: " + scopeReq.customerOrganizationId(),
                        HttpStatus.BAD_REQUEST,
                        INVALID_PARTNER_REQUEST);
            }
            optionalBounded(scopeReq.priceListId(), "priceListId", 128);
            if (!accountLookup.existsActiveOrganization(scopeReq.customerOrganizationId())) {
                throw new ResourceNotFoundException("Organization", scopeReq.customerOrganizationId());
            }
        }

        Instant now = clock.instant();
        PartnerAccount partner = PartnerAccount.builder()
                .id(UUID.randomUUID())
                .tenantId(actor.tenantId())
                .organizationId(request.organizationId())
                .partnerName(partnerName)
                .tier(tier)
                .status(initialStatus)
                .assignedPricebookId(assignedPricebookId)
                .partnerRole(partnerRole)
                .onboardedBy(actor.actorId())
                .onboardedAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();
        PartnerAccount savedPartner = partnerRepository.saveAndFlush(partner);

        List<PartnerAccountScope> savedScopes = new ArrayList<>(requestedScopes.size());
        List<Long> scopedCustomerIds = new ArrayList<>(requestedScopes.size());
        for (AssignPartnerScopeRequest scopeReq : requestedScopes) {
            PartnerAccountScope scope = PartnerAccountScope.builder()
                    .id(UUID.randomUUID())
                    .tenantId(actor.tenantId())
                    .partnerAccountId(savedPartner.getId())
                    .customerOrganizationId(scopeReq.customerOrganizationId())
                    .priceListId(blankToNull(scopeReq.priceListId()))
                    .assignedBy(actor.actorId())
                    .assignedAt(now)
                    .createdAt(now)
                    .build();
            savedScopes.add(scopeRepository.saveAndFlush(scope));
            scopedCustomerIds.add(scopeReq.customerOrganizationId());
        }

        eventPublisher.publishPartnerOnboarded(
                new PartnerOnboardedEvent(
                        UUID.randomUUID(),
                        savedPartner.getId(),
                        savedPartner.getTenantId(),
                        savedPartner.getOrganizationId(),
                        savedPartner.getPartnerName(),
                        savedPartner.getTier(),
                        savedPartner.getStatus(),
                        savedPartner.getAssignedPricebookId(),
                        savedPartner.getPartnerRole(),
                        List.copyOf(scopedCustomerIds),
                        savedPartner.getOnboardedBy(),
                        savedPartner.getOnboardedAt()),
                actor.actorId());

        return PartnerAccountResponse.from(savedPartner, savedScopes);
    }

    public PartnerAccountScopeResponse assignScope(UUID partnerAccountId, AssignPartnerScopeRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        if (request == null || request.customerOrganizationId() == null) {
            throw new BusinessException("customerOrganizationId is required",
                    HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
        }
        String priceListId = optionalBounded(request.priceListId(), "priceListId", 128);
        PartnerAccount partner = loadScopedPartner(partnerAccountId, actor.tenantId());
        if (partner.getStatus() == PartnerStatus.OFFBOARDED) {
            throw new BusinessException("Cannot assign account scopes to an OFFBOARDED partner",
                    HttpStatus.CONFLICT, PARTNER_NOT_ACTIVE);
        }
        if (!accountLookup.existsActiveOrganization(request.customerOrganizationId())) {
            throw new ResourceNotFoundException("Organization", request.customerOrganizationId());
        }
        if (scopeRepository.existsByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(
                actor.tenantId(), partner.getId(), request.customerOrganizationId())) {
            throw new BusinessException(
                    "Customer organization is already assigned to this partner",
                    HttpStatus.CONFLICT,
                    PARTNER_SCOPE_ALREADY_ASSIGNED);
        }

        Instant now = clock.instant();
        PartnerAccountScope scope = PartnerAccountScope.builder()
                .id(UUID.randomUUID())
                .tenantId(actor.tenantId())
                .partnerAccountId(partner.getId())
                .customerOrganizationId(request.customerOrganizationId())
                .priceListId(priceListId)
                .assignedBy(actor.actorId())
                .assignedAt(now)
                .createdAt(now)
                .build();
        return PartnerAccountScopeResponse.from(scopeRepository.saveAndFlush(scope));
    }

    @Transactional(readOnly = true)
    public List<PartnerAccountScopeResponse> listScopedAccounts(UUID partnerAccountId) {
        AuthenticatedActor actor = requireHumanWithTenant();
        PartnerAccount partner = loadScopedPartner(partnerAccountId, actor.tenantId());
        return scopeRepository
                .findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(actor.tenantId(), partner.getId())
                .stream()
                .map(PartnerAccountScopeResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public PartnerAccountResponse getPartner(UUID partnerAccountId) {
        AuthenticatedActor actor = requireHumanWithTenant();
        PartnerAccount partner = loadScopedPartner(partnerAccountId, actor.tenantId());
        List<PartnerAccountScope> scopes = scopeRepository
                .findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(actor.tenantId(), partner.getId());
        return PartnerAccountResponse.from(partner, scopes);
    }

    @Transactional(readOnly = true)
    public List<PartnerAccountResponse> listPartners(PartnerStatus status) {
        AuthenticatedActor actor = requireHumanWithTenant();
        return partnerRepository.findScoped(actor.tenantId(), status).stream()
                .map(partner -> PartnerAccountResponse.from(
                        partner,
                        scopeRepository.findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(
                                actor.tenantId(), partner.getId())))
                .toList();
    }

    public PartnerAccountResponse updateStatus(UUID partnerAccountId, UpdatePartnerStatusRequest request) {
        AuthenticatedActor actor = requireHumanWithTenant();
        if (request == null || request.status() == null) {
            throw new BusinessException("status is required",
                    HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
        }
        PartnerAccount partner = loadScopedPartner(partnerAccountId, actor.tenantId());
        if (partner.getStatus() == PartnerStatus.OFFBOARDED && request.status() != PartnerStatus.OFFBOARDED) {
            throw new BusinessException(
                    "Offboarded partner cannot transition back to " + request.status(),
                    HttpStatus.CONFLICT,
                    INVALID_PARTNER_STATUS_TRANSITION);
        }
        partner.setStatus(request.status());
        partner.setUpdatedAt(clock.instant());
        PartnerAccount saved = partnerRepository.saveAndFlush(partner);
        List<PartnerAccountScope> scopes = scopeRepository
                .findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(actor.tenantId(), saved.getId());
        return PartnerAccountResponse.from(saved, scopes);
    }

    @Transactional(readOnly = true)
    public PartnerAccountScopeResponse assertPartnerCanAccessAccount(
            String tenantId, UUID partnerAccountId, Long customerOrganizationId) {
        String cleanTenant = requireTenantArg(tenantId);
        if (partnerAccountId == null || customerOrganizationId == null) {
            throw new BusinessException("partnerAccountId and customerOrganizationId are required",
                    HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
        }
        PartnerAccount partner = requireActivePartnerForGuard(cleanTenant, partnerAccountId);
        PartnerAccountScope scope = scopeRepository
                .findByTenantIdAndPartnerAccountIdAndCustomerOrganizationId(
                        cleanTenant, partner.getId(), customerOrganizationId)
                .orElseThrow(() -> new BusinessException(
                        "Partner is not authorized to access customer organization " + customerOrganizationId,
                        HttpStatus.FORBIDDEN,
                        PARTNER_ACCOUNT_OUT_OF_SCOPE));
        return PartnerAccountScopeResponse.from(scope);
    }

    @Transactional(readOnly = true)
    public void assertPartnerCanAccessPriceList(String tenantId, UUID partnerAccountId, String priceListId) {
        String cleanTenant = requireTenantArg(tenantId);
        String cleanPriceList = blankToNull(priceListId);
        if (partnerAccountId == null || cleanPriceList == null) {
            throw new BusinessException("partnerAccountId and priceListId are required",
                    HttpStatus.BAD_REQUEST, INVALID_PARTNER_REQUEST);
        }
        PartnerAccount partner = requireActivePartnerForGuard(cleanTenant, partnerAccountId);
        if (cleanPriceList.equals(blankToNull(partner.getAssignedPricebookId()))) {
            return;
        }
        boolean matchedScope = scopeRepository
                .findByTenantIdAndPartnerAccountIdOrderByAssignedAtAscIdAsc(cleanTenant, partner.getId())
                .stream()
                .map(partnerAccountScope -> partnerAccountScope.getPriceListId())
                .map(PartnerOnboardingService::blankToNull)
                .anyMatch(cleanPriceList::equals);
        if (!matchedScope) {
            throw new BusinessException(
                    "Partner is not authorized to quote with price list " + cleanPriceList,
                    HttpStatus.FORBIDDEN,
                    PARTNER_PRICE_LIST_OUT_OF_SCOPE);
        }
    }

    @Transactional(readOnly = true)
    public PartnerAccessCheckResponse checkPartnerAccessForCurrentTenant(
            UUID partnerAccountId, Long customerOrganizationId, String priceListId) {
        AuthenticatedActor actor = requireHumanWithTenant();
        PartnerAccountScopeResponse scope = assertPartnerCanAccessAccount(
                actor.tenantId(), partnerAccountId, customerOrganizationId);
        String cleanPriceList = blankToNull(priceListId);
        if (cleanPriceList != null) {
            assertPartnerCanAccessPriceList(actor.tenantId(), partnerAccountId, cleanPriceList);
        }
        String effectivePriceList = cleanPriceList != null ? cleanPriceList : scope.priceListId();
        return new PartnerAccessCheckResponse(partnerAccountId, customerOrganizationId, effectivePriceList, true);
    }

    private PartnerAccount requireActivePartnerForGuard(String tenantId, UUID partnerAccountId) {
        PartnerAccount partner = partnerRepository.findByIdAndTenantId(partnerAccountId, tenantId)
                .orElseThrow(() -> new BusinessException(
                        "Partner account not accessible in tenant",
                        HttpStatus.FORBIDDEN,
                        PARTNER_ACCESS_DENIED));
        if (partner.getStatus() != PartnerStatus.ACTIVE) {
            throw new BusinessException(
                    "Partner account is not ACTIVE (current status: " + partner.getStatus() + ")",
                    HttpStatus.FORBIDDEN,
                    PARTNER_NOT_ACTIVE);
        }
        return partner;
    }

    private PartnerAccount loadScopedPartner(UUID partnerAccountId, String tenantId) {
        if (partnerAccountId == null) {
            throw new ResourceNotFoundException("PartnerAccount", "null");
        }
        return partnerRepository.findByIdAndTenantId(partnerAccountId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("PartnerAccount", partnerAccountId.toString()));
    }

    private AuthenticatedActor requireHumanWithTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for partner onboarding operations",
                        HttpStatus.UNAUTHORIZED,
                        AUTHENTICATION_REQUIRED));
        String tenantId = blankToNull(user.getTenantId());
        if (tenantId == null) {
            throw new BusinessException(
                    "Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN,
                    TENANT_REQUIRED);
        }
        String actorId = blankToNull(user.getUserId());
        if (actorId == null) {
            throw new BusinessException(
                    "Authenticated user identity is required",
                    HttpStatus.UNAUTHORIZED,
                    AUTHENTICATION_REQUIRED);
        }
        return new AuthenticatedActor(tenantId, actorId);
    }

    private static String requireTenantArg(String tenantId) {
        String clean = blankToNull(tenantId);
        if (clean == null) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return clean;
    }

    private static String requireNonBlank(String value, String field, int maxLength) {
        String normalized = blankToNull(value);
        if (normalized == null || normalized.length() > maxLength) {
            throw new BusinessException(
                    field + " is required and must be at most " + maxLength + " characters",
                    HttpStatus.BAD_REQUEST,
                    INVALID_PARTNER_REQUEST);
        }
        return normalized;
    }

    private static String optionalBounded(String value, String field, int maxLength) {
        String normalized = blankToNull(value);
        if (normalized != null && normalized.length() > maxLength) {
            throw new BusinessException(
                    field + " must be at most " + maxLength + " characters",
                    HttpStatus.BAD_REQUEST,
                    INVALID_PARTNER_REQUEST);
        }
        return normalized;
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private record AuthenticatedActor(String tenantId, String actorId) {
    }
}
