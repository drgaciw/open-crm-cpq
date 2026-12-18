package com.opencrm.contract.usage.ingestion;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-557 (Capacity meter definitions) and DRG-470 (Idempotent usage ingestion) fail-closed REST API.
 *
 * <p>Admin-only ({@link UsageIngestionSecurityConfiguration}); tenant identity is extracted exclusively
 * from the verified JWT {@code tid} UUID claim (missing/non-UUID -> {@code 403 TENANT_REQUIRED}).</p>
 */
@RestController
@RequestMapping(UsageIngestionController.BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Usage Ingestion & Meters", description = "Tenant-scoped capacity meter definitions and idempotent usage ingestion (DRG-557 / DRG-470)")
public class UsageIngestionController {

    static final String BASE_PATH = "/api/v1/contracts";
    private static final String METERS = "/meters";
    public static final String METERS_PATH = BASE_PATH + METERS;
    private static final String USAGE_RECORDS = "/usage-records";
    public static final String USAGE_RECORDS_PATH = BASE_PATH + USAGE_RECORDS;

    private final UsageIngestionService service;

    @PostMapping(METERS)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "CreateMeterDefinition",
            description = "Admin only. Registers a tenant-scoped capacity/usage meter definition. 409 METER_CODE_EXISTS on duplicate metricCode.")
    public ApiResponse<MeterDefinitionDto> createMeter(@Valid @RequestBody CreateMeterDefinitionRequest request) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.createMeter(caller.tenantId(), caller.actor(), request),
                "Meter definition created successfully");
    }

    @GetMapping(METERS)
    @Operation(summary = "ListMeterDefinitions",
            description = "Admin only. Lists capacity/usage meter definitions scoped strictly to the caller's verified JWT tenant.")
    public ApiResponse<List<MeterDefinitionDto>> listMeters() {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.listMeters(caller.tenantId()));
    }

    @PostMapping(USAGE_RECORDS)
    @Operation(summary = "IngestUsage",
            description = "Admin only. Idempotently ingests a usage reading: 201 on initial create, 200 on matching replay, 409 IDEMPOTENCY_CONFLICT on digest mismatch.")
    public ResponseEntity<ApiResponse<UsageRecordDto>> ingest(@Valid @RequestBody IngestUsageRequest request) {
        CallerContext caller = requireCaller();
        IngestUsageOutcome outcome = service.ingest(caller.tenantId(), caller.actor(), request);
        HttpStatus status = outcome.created() ? HttpStatus.CREATED : HttpStatus.OK;
        String message = outcome.created() ? "Usage record ingested successfully" : "Usage record replayed idempotently";
        return ResponseEntity.status(status).body(ApiResponse.success(outcome.record(), message));
    }

    @GetMapping(USAGE_RECORDS)
    @Operation(summary = "ListUsageRecords",
            description = "Admin only. Lists tenant-scoped usage records filtered by subscriptionId and optional metricCode, from, and to instants.")
    public ApiResponse<List<UsageRecordDto>> listUsageRecords(
            @RequestParam(required = false) String subscriptionId,
            @RequestParam(required = false) String metricCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.listUsageRecords(caller.tenantId(), subscriptionId, metricCode, from, to));
    }

    private record CallerContext(UUID tenantId, String actor) {
    }

    private static CallerContext requireCaller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw tenantRequired();
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        UUID tenantId;
        try {
            if (tid == null || tid.isBlank()) {
                throw new IllegalArgumentException("missing tid");
            }
            tenantId = UUID.fromString(tid.trim());
        } catch (IllegalArgumentException ex) {
            throw tenantRequired();
        }
        String actor = jwt.getToken().getSubject();
        if (actor == null || actor.isBlank()) {
            actor = jwt.getName();
        }
        return new CallerContext(tenantId, actor == null || actor.isBlank() ? "unknown" : actor);
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token",
                HttpStatus.FORBIDDEN, UsageIngestionService.TENANT_REQUIRED_CODE);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> fieldError.getField())
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + details,
                UsageIngestionService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed usage ingestion request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
