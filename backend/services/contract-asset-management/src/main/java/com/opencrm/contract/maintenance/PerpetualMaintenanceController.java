package com.opencrm.contract.maintenance;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.ContractLineDto;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RegisterLicensedLineRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityRequest;
import com.opencrm.contract.maintenance.PerpetualMaintenanceDtos.RenewalEligibilityResponse;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-556 fail-closed DTO REST API for perpetual licence + maintenance linkage and RN5 renewal eligibility.
 *
 * <p>Tenant is derived strictly from verified JWT {@code tid} via {@link CallerTenant#required()}
 * ({@code 403 TENANT_REQUIRED} when absent/invalid); caller actor is resolved via
 * {@link SecurityUtils#getCurrentCaller()}.</p>
 */
@RestController
@RequestMapping(PerpetualMaintenanceController.BASE_PATH)
@Tag(name = "Perpetual & Maintenance Linkage", description = "DRG-556 perpetual licence + maintenance linkage and RN5 renewal eligibility")
public class PerpetualMaintenanceController {

    public static final String BASE_PATH = "/api/v1/contracts/{contractId}/license-lines";

    private final PerpetualMaintenanceLinkageService service;

    public PerpetualMaintenanceController(PerpetualMaintenanceLinkageService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "ListContractLicenseLines",
            description = "Commercial roles + Admin. Lists contract lines with licenseModel, isPermanent, and relatedPerpetualLineId.")
    public ApiResponse<List<ContractLineDto>> listLines(@PathVariable UUID contractId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.listLines(tenantId, contractId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "RegisterContractLicenseLine",
            description = "Admin only. Registers a licensed/linked contract line enforcing A1/A2/A3/A5 invariants.")
    public ApiResponse<ContractLineDto> registerLine(
            @PathVariable UUID contractId,
            @Valid @RequestBody RegisterLicensedLineRequest request) {
        UUID tenantId = CallerTenant.required();
        Caller caller = SecurityUtils.getCurrentCaller()
                .orElseThrow(() -> new BusinessException(
                        "Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED"));
        return ApiResponse.success(
                service.registerLine(tenantId, caller.actorId(), contractId, request),
                "Contract license line registered successfully");
    }

    @PostMapping("/renewal-eligibility")
    @Operation(summary = "EvaluateRenewalEligibility",
            description = "Commercial roles + Admin. Evaluates RN5 / A4 / A6 renewal eligibility without pricing.")
    public ApiResponse<RenewalEligibilityResponse> evaluateRenewalEligibility(
            @PathVariable UUID contractId,
            @Valid @RequestBody RenewalEligibilityRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.evaluateRenewalEligibility(tenantId, contractId, request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + details,
                PerpetualMaintenanceLinkageService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed perpetual maintenance request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
