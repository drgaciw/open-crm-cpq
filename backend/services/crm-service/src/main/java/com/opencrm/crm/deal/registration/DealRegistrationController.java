package com.opencrm.crm.deal.registration;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.ApproveRegistrationRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.DealRegistrationResponse;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RegisterDealRequest;
import com.opencrm.crm.deal.registration.DealRegistrationDtos.RejectRegistrationRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-498 / BC-16-03 REST API for partner deal registration and approval.
 */
@RestController
@RequestMapping(DealRegistrationController.PATH)
@RequiredArgsConstructor
@Tag(name = "Deal Registrations", description = "DRG-498 partner deal registration and conflict approval")
public class DealRegistrationController {

    public static final String PATH = "/api/v1/deal-registrations";

    private final DealRegistrationService service;

    @PostMapping
    @Operation(summary = "Register a partner deal against an account with duplicate-account conflict detection")
    public ResponseEntity<ApiResponse<DealRegistrationResponse>> registerDeal(
            @Valid @RequestBody RegisterDealRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.registerDeal(request), "Deal registration submitted"));
    }

    @GetMapping
    @Operation(summary = "List tenant-scoped partner deal registrations")
    public ApiResponse<List<DealRegistrationResponse>> listRegistrations(
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) DealRegistrationStatus status) {
        return ApiResponse.success(service.listRegistrations(accountId, status));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a tenant-scoped partner deal registration by ID")
    public ApiResponse<DealRegistrationResponse> getRegistration(@PathVariable UUID id) {
        return ApiResponse.success(service.getRegistration(id));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve a submitted or conflict-flagged partner deal registration")
    public ApiResponse<DealRegistrationResponse> approveRegistration(
            @PathVariable UUID id,
            @RequestBody(required = false) ApproveRegistrationRequest request) {
        return ApiResponse.success(service.approveRegistration(id, request), "Deal registration approved");
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject a submitted or conflict-flagged partner deal registration")
    public ApiResponse<DealRegistrationResponse> rejectRegistration(
            @PathVariable UUID id,
            @Valid @RequestBody RejectRegistrationRequest request) {
        return ApiResponse.success(service.rejectRegistration(id, request), "Deal registration rejected");
    }
}
