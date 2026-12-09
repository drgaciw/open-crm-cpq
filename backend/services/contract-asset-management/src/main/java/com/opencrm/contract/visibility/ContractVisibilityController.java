package com.opencrm.contract.visibility;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.contract.visibility.ContractVisibilityDtos.AuditVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.ContractOwnershipDto;
import com.opencrm.contract.visibility.ContractVisibilityDtos.EvaluateVisibilityRequest;
import com.opencrm.contract.visibility.ContractVisibilityDtos.EvaluateVisibilityResponse;
import com.opencrm.contract.visibility.ContractVisibilityDtos.TransferOwnerRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-595 REST API for contract visibility evaluation, ownership side-table reads/transfers,
 * and same-tenant read-only audit inspection.
 *
 * <p>Tenant is derived strictly from verified JWT {@code tid} via {@link CallerTenant#required()}.
 * Caller identity and read-only Sales Ops / Finance claims are derived strictly from verified
 * {@link Authentication} via {@link CallerVisibilityProfile#fromAuthentication(Authentication)}.</p>
 */
@RestController
@RequestMapping("/api/v1/contracts/{contractId}")
@Tag(name = "Contract Visibility & Ownership", description = "DRG-595 contract ownership and read-only Sales Ops / Finance visibility")
public class ContractVisibilityController {

    private final ContractVisibilityService service;

    public ContractVisibilityController(ContractVisibilityService service) {
        this.service = service;
    }

    @PostMapping("/visibility/evaluate")
    @Operation(summary = "EvaluateContractVisibility",
            description = "Evaluates DRG-595 access for a contract verb (owner, Admin, or read-only Sales Ops / Finance).")
    public ApiResponse<EvaluateVisibilityResponse> evaluate(@PathVariable UUID contractId,
                                                            @RequestBody EvaluateVisibilityRequest request,
                                                            Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        ContractVisibilityAction action = request == null ? null : request.action();
        return ApiResponse.success(
                service.evaluateAccess(tenantId, caller, contractId, action),
                "Contract visibility evaluated");
    }

    @GetMapping("/visibility/audit")
    @Operation(summary = "ReadContractVisibilityAudit",
            description = "Returns same-tenant ownership and contract audit event IDs with zero writes.")
    public ApiResponse<AuditVisibilityResponse> readAudit(@PathVariable UUID contractId,
                                                          Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        return ApiResponse.success(
                service.readAuditEvents(tenantId, caller, contractId),
                "Contract audit history retrieved");
    }

    @GetMapping("/ownership")
    @Operation(summary = "GetContractOwnership",
            description = "Reads the contract_owners side table without modifying contracts or amendment_documents.")
    public ApiResponse<ContractOwnershipDto> getOwnership(@PathVariable UUID contractId,
                                                          Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        return ApiResponse.success(
                service.getOwnership(tenantId, caller, contractId),
                "Contract ownership retrieved");
    }

    @PutMapping("/ownership")
    @Operation(summary = "TransferContractOwnership",
            description = "Assigns or transfers contract ownership in contract_owners and appends an immutable audit row.")
    public ApiResponse<ContractOwnershipDto> transferOwnership(@PathVariable UUID contractId,
                                                               @RequestBody TransferOwnerRequest request,
                                                               Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        return ApiResponse.success(
                service.assignOrTransferOwner(tenantId, caller, contractId, request),
                "Contract ownership updated");
    }
}
