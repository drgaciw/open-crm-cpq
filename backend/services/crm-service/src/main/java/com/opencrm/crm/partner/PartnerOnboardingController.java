package com.opencrm.crm.partner;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.AssignPartnerScopeRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.OnboardPartnerRequest;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccessCheckResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.PartnerAccountScopeResponse;
import com.opencrm.crm.partner.PartnerOnboardingDtos.UpdatePartnerStatusRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-496 / BC-16-01 REST API for Partner Onboarding & Partner Quoting Access.
 * Mounted under the existing gateway-routed {@code /api/v1/organizations/**} prefix.
 */
@RestController
@RequestMapping(PartnerOnboardingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Partner Onboarding", description = "DRG-496 channel partner onboarding and account/price-list scoping")
public class PartnerOnboardingController {

    public static final String PATH = "/api/v1/organizations/partners";

    private final PartnerOnboardingService service;

    @PostMapping
    @Operation(summary = "Onboard a channel partner account with optional initial customer scopes")
    public ResponseEntity<ApiResponse<PartnerAccountResponse>> onboardPartner(
            @Valid @RequestBody OnboardPartnerRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.onboardPartner(request), "Partner onboarded"));
    }

    @GetMapping
    @Operation(summary = "List tenant-scoped channel partners")
    public ApiResponse<List<PartnerAccountResponse>> listPartners(
            @RequestParam(required = false) PartnerStatus status) {
        return ApiResponse.success(service.listPartners(status));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a tenant-scoped channel partner by ID")
    public ApiResponse<PartnerAccountResponse> getPartner(@PathVariable UUID id) {
        return ApiResponse.success(service.getPartner(id));
    }

    @PutMapping("/{id}/status")
    @Operation(summary = "Update channel partner lifecycle status")
    public ApiResponse<PartnerAccountResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdatePartnerStatusRequest request) {
        return ApiResponse.success(service.updateStatus(id, request), "Partner status updated");
    }

    @PostMapping("/{id}/scopes")
    @Operation(summary = "Assign a scoped customer organization and optional price list to a partner")
    public ResponseEntity<ApiResponse<PartnerAccountScopeResponse>> assignScope(
            @PathVariable UUID id,
            @Valid @RequestBody AssignPartnerScopeRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.assignScope(id, request), "Partner scope assigned"));
    }

    @GetMapping("/{id}/scopes")
    @Operation(summary = "List scoped customer organizations assigned to a partner")
    public ApiResponse<List<PartnerAccountScopeResponse>> listScopedAccounts(@PathVariable UUID id) {
        return ApiResponse.success(service.listScopedAccounts(id));
    }

    @GetMapping("/{id}/access-check")
    @Operation(summary = "Verify whether an active partner may access a customer account and optional price list")
    public ApiResponse<PartnerAccessCheckResponse> checkAccess(
            @PathVariable UUID id,
            @RequestParam Long customerOrganizationId,
            @RequestParam(required = false) String priceListId) {
        return ApiResponse.success(
                service.checkPartnerAccessForCurrentTenant(id, customerOrganizationId, priceListId));
    }
}
