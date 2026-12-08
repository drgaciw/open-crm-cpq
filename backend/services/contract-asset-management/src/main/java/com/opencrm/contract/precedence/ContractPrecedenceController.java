package com.opencrm.contract.precedence;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.ContractPrecedenceStateDto;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceRequest;
import com.opencrm.contract.precedence.ContractPrecedenceDtos.TransferPrecedenceResponse;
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

import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-592 REST API for reading contract precedence chains and executing Admin-only
 * {@code NEW_CONTRACT} precedence transfers.
 */
@RestController
@RequestMapping(ContractPrecedenceController.BASE_PATH)
@Tag(name = "Contract Precedence", description = "DRG-592 contract precedence chain and NEW_CONTRACT transfer")
public class ContractPrecedenceController {

    public static final String BASE_PATH = "/api/v1/contracts/{contractId}/precedence";

    private final ContractPrecedenceService service;

    public ContractPrecedenceController(ContractPrecedenceService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "GetContractPrecedence",
            description = "Commercial roles + Admin. Returns the contract header's precedence state and full chain.")
    public ApiResponse<ContractPrecedenceStateDto> getPrecedence(@PathVariable UUID contractId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.getPrecedenceState(tenantId, contractId));
    }

    @PostMapping("/transfer")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "TransferContractPrecedence",
            description = "Admin only. Establishes a NEW_CONTRACT successor from an EXECUTED amendment, retargets subscriptions, and records BC-20 audit entries.")
    public ApiResponse<TransferPrecedenceResponse> transferPrecedence(
            @PathVariable UUID contractId,
            @Valid @RequestBody TransferPrecedenceRequest request) {
        UUID tenantId = CallerTenant.required();
        Caller caller = SecurityUtils.getCurrentCaller()
                .orElseThrow(() -> new BusinessException(
                        "Authentication is required", HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED"));
        return ApiResponse.success(
                service.establishNewContractPrecedence(tenantId, caller.actorId(), contractId, request),
                "Contract precedence transferred");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + fields,
                ContractPrecedenceService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed contract precedence request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
