package com.opencrm.contract.renewalsettings;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityRequest;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.KickoffEligibilityResponse;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsAuditDto;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.RenewalSettingsDto;
import com.opencrm.contract.renewalsettings.RenewalAutomationSettingsDtos.UpsertRenewalSettingsRequest;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-596 REST API for per-contract renewal automation settings, append-only audit trail,
 * and pure kickoff eligibility evaluation.
 */
@RestController
@RequestMapping(RenewalAutomationSettingsController.BASE_PATH)
@Tag(name = "Renewal Automation Settings", description = "DRG-596 per-contract renewal settings, audit, and kickoff eligibility")
public class RenewalAutomationSettingsController {

    public static final String BASE_PATH = "/api/v1/contracts/{contractId}/renewal-settings";

    private final RenewalAutomationSettingsService service;

    public RenewalAutomationSettingsController(RenewalAutomationSettingsService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "GetRenewalSettings",
            description = "Commercial roles + Admin. Returns persisted settings or safe OFF defaults without writing.")
    public ApiResponse<RenewalSettingsDto> getSettings(@PathVariable UUID contractId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.getOrDefault(tenantId, contractId));
    }

    @PutMapping
    @Operation(summary = "UpsertRenewalSettings",
            description = "Admin only. Persists per-contract renewal settings and appends an immutable audit row.")
    public ApiResponse<RenewalSettingsDto> upsertSettings(
            @PathVariable UUID contractId,
            @Valid @RequestBody UpsertRenewalSettingsRequest request) {
        UUID tenantId = CallerTenant.required();
        Caller caller = SecurityUtils.getCurrentCaller()
                .orElseThrow(() -> new BusinessException(
                        "Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED"));
        return ApiResponse.success(
                service.upsertSettings(tenantId, caller.actorId(), contractId, request),
                "Renewal automation settings updated");
    }

    @GetMapping("/audit")
    @Operation(summary = "ListRenewalSettingsAudit",
            description = "Commercial roles + Admin. Lists append-only audit entries for contract renewal settings.")
    public ApiResponse<List<RenewalSettingsAuditDto>> getAudit(@PathVariable UUID contractId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.listAuditTrail(tenantId, contractId));
    }

    @PostMapping("/kickoff-eligibility")
    @Operation(summary = "EvaluateKickoffEligibility",
            description = "Commercial roles + Admin. Pure 4-state kickoff eligibility evaluation with zero side effects.")
    public ApiResponse<KickoffEligibilityResponse> evaluateKickoffEligibility(
            @PathVariable UUID contractId,
            @Valid @RequestBody KickoffEligibilityRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.evaluateKickoffEligibility(tenantId, contractId, request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + fields,
                RenewalAutomationSettingsService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed renewal settings request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
