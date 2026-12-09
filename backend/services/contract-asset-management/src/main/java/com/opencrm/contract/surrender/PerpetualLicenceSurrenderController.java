package com.opencrm.contract.surrender;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ConfirmRevocationRequest;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.PerpetualLicenceSurrenderDto;
import com.opencrm.contract.surrender.LicenceSurrenderDtos.ScheduleSurrenderRequest;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-574 REST API for scheduling perpetual licence surrender and confirming entitlement revocation.
 *
 * <p>Tenant is derived strictly via {@link CallerTenant#required()} and actor via {@link CurrentActor}
 * / verified JWT principal. RBAC is enforced by {@link LicenceSurrenderSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(PerpetualLicenceSurrenderController.BASE_PATH)
@Tag(name = "Perpetual Licence Surrender", description = "DRG-574 perpetual licence surrender and revocation lifecycle")
public class PerpetualLicenceSurrenderController {

    public static final String BASE_PATH = "/api/v1/contracts/licence-surrenders";

    private final PerpetualLicenceSurrenderService service;
    private final ObjectProvider<CurrentActor> currentActorProvider;

    public PerpetualLicenceSurrenderController(
            PerpetualLicenceSurrenderService service,
            ObjectProvider<CurrentActor> currentActorProvider) {
        this.service = service;
        this.currentActorProvider = currentActorProvider;
    }

    @PostMapping("/schedule")
    @Operation(summary = "Schedule durable post-commit perpetual licence revocation (wire actionCode=TERMINATE)")
    public ResponseEntity<ApiResponse<PerpetualLicenceSurrenderDto>> schedule(
            @Valid @RequestBody ScheduleSurrenderRequest request) {
        UUID tenantId = CallerTenant.required();
        String actorId = resolveActorId();
        PerpetualLicenceSurrenderDto dto = service.scheduleSurrender(tenantId, actorId, request);
        HttpStatus status = dto.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.success(dto,
                dto.idempotentReplay()
                        ? "Perpetual licence surrender schedule replayed"
                        : "Perpetual licence surrender scheduled"));
    }

    @PostMapping("/{id}/confirm-revocation")
    @Operation(summary = "Confirm perpetual licence entitlement revocation and transition commitment to SURRENDERED")
    public ApiResponse<PerpetualLicenceSurrenderDto> confirmRevocation(
            @PathVariable UUID id,
            @Valid @RequestBody ConfirmRevocationRequest request) {
        UUID tenantId = CallerTenant.required();
        String actorId = resolveActorId();
        return ApiResponse.success(service.confirmRevocation(tenantId, actorId, id, request),
                "Perpetual licence revocation confirmed");
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read a perpetual licence surrender record strictly within the caller's tenant")
    public ApiResponse<PerpetualLicenceSurrenderDto> getById(@PathVariable UUID id) {
        return ApiResponse.success(service.getById(CallerTenant.required(), id));
    }

    private String resolveActorId() {
        CurrentActor currentActor = currentActorProvider.getIfAvailable();
        if (currentActor != null) {
            return currentActor.caller()
                    .map(Caller::actorId)
                    .orElseThrow(() -> new BusinessException("Verified principal actor is required",
                            HttpStatus.FORBIDDEN, PerpetualLicenceSurrenderService.ACTOR_REQUIRED));
        }
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .orElseThrow(() -> new BusinessException("Verified principal actor is required",
                        HttpStatus.FORBIDDEN, PerpetualLicenceSurrenderService.ACTOR_REQUIRED));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + fields,
                PerpetualLicenceSurrenderService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> handleBadParam(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Invalid parameter: " + ex.getName(),
                PerpetualLicenceSurrenderService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed perpetual licence surrender request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
