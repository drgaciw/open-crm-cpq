package com.opencrm.crm.partner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Request, response, and domain-event DTOs for DRG-496 Partner Onboarding & Scoping.
 */
public final class PartnerOnboardingDtos {

    private PartnerOnboardingDtos() {
    }

    public record OnboardPartnerRequest(
            @NotNull Long organizationId,
            @NotBlank @Size(max = 255) String partnerName,
            @NotBlank @Size(max = 64) String tier,
            PartnerStatus status,
            @Size(max = 128) String assignedPricebookId,
            @Size(max = 64) String partnerRole,
            @Valid List<AssignPartnerScopeRequest> scopedAccounts) {
    }

    public record AssignPartnerScopeRequest(
            @NotNull Long customerOrganizationId,
            @Size(max = 128) String priceListId) {
    }

    public record UpdatePartnerStatusRequest(
            @NotNull PartnerStatus status) {
    }

    public record PartnerAccountScopeResponse(
            UUID id,
            UUID partnerAccountId,
            Long customerOrganizationId,
            String priceListId,
            String assignedBy,
            Instant assignedAt) {

        public static PartnerAccountScopeResponse from(PartnerAccountScope scope) {
            return new PartnerAccountScopeResponse(
                    scope.getId(),
                    scope.getPartnerAccountId(),
                    scope.getCustomerOrganizationId(),
                    scope.getPriceListId(),
                    scope.getAssignedBy(),
                    scope.getAssignedAt());
        }
    }

    public record PartnerAccountResponse(
            UUID id,
            String tenantId,
            Long organizationId,
            String partnerName,
            String tier,
            PartnerStatus status,
            String assignedPricebookId,
            String partnerRole,
            String onboardedBy,
            Instant onboardedAt,
            List<PartnerAccountScopeResponse> scopes) {

        public static PartnerAccountResponse from(PartnerAccount partner, List<PartnerAccountScope> scopes) {
            List<PartnerAccountScopeResponse> mappedScopes = scopes == null
                    ? List.of()
                    : scopes.stream().map(PartnerAccountScopeResponse::from).toList();
            return new PartnerAccountResponse(
                    partner.getId(),
                    partner.getTenantId(),
                    partner.getOrganizationId(),
                    partner.getPartnerName(),
                    partner.getTier(),
                    partner.getStatus(),
                    partner.getAssignedPricebookId(),
                    partner.getPartnerRole(),
                    partner.getOnboardedBy(),
                    partner.getOnboardedAt(),
                    mappedScopes);
        }
    }

    public record PartnerAccessCheckResponse(
            UUID partnerAccountId,
            Long customerOrganizationId,
            String priceListId,
            boolean allowed) {
    }

    public record PartnerOnboardedEvent(
            UUID eventId,
            UUID partnerAccountId,
            String tenantId,
            Long organizationId,
            String partnerName,
            String tier,
            PartnerStatus status,
            String assignedPricebookId,
            String partnerRole,
            List<Long> scopedCustomerOrganizationIds,
            String onboardedBy,
            Instant onboardedAt) {
    }
}
