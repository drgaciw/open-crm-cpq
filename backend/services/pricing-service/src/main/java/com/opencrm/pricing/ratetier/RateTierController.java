package com.opencrm.pricing.ratetier;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * DRG-337 (BC-03-12) usage-tier rating REST API.
 *
 * <p>Fail-closed DTO-only boundary (ADR-006, ADR-016):
 * <ul>
 *   <li>Tenant identity is read exclusively from the verified JWT {@code tid} claim (missing/blank ->
 *       {@code 403 TENANT_REQUIRED}; never falls back to request body).</li>
 *   <li>{@code POST /api/v1/pricing/rate-tiers} is restricted to {@code Admin}
 *       ({@link RateTierSecurityConfiguration}).</li>
 *   <li>{@code GET /{uuid}}, {@code GET /resolve}, and {@code POST /evaluate} allow commercial roles
 *       ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}) and
 *       {@code Internal.Invoke}.</li>
 * </ul>
 */
@RestController
@RequestMapping(RateTierController.PATH)
@RequiredArgsConstructor
@Tag(name = "Usage Rate Tiers", description = "Tenant-scoped usage-tier schedules and deterministic quoting-time evaluation (DRG-337)")
public class RateTierController {

    public static final String PATH = "/api/v1/pricing/rate-tiers";

    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private final RateTierService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "CreateRateTierSchedule",
            description = "Admin only. Creates a tenant-scoped usage rate-tier schedule. Returns 409 RATE_TIER_SCHEDULE_OVERLAP on overlapping validity window.")
    public ApiResponse<RateTierScheduleDto> create(@Valid @RequestBody CreateRateTierScheduleRequest request) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(service.create(tenantId, request), "Rate tier schedule created successfully");
    }

    @GetMapping("/resolve")
    @Operation(summary = "ResolveRateTierSchedule",
            description = "Resolves the active usage rate-tier schedule for (productExternalId, metricCode, currencyCode, asOfDate) in the caller's tenant. Cross-tenant returns 404.")
    public ApiResponse<RateTierScheduleDto> resolve(
            @RequestParam(required = false) String productExternalId,
            @RequestParam(required = false) String metricCode,
            @Parameter(description = "Three upper-case letters")
            @RequestParam(required = false) String currencyCode,
            @Parameter(description = "Alias for currencyCode")
            @RequestParam(required = false) String currency,
            @Parameter(description = "ISO date YYYY-MM-DD; defaults to today")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOfDate,
            @Parameter(description = "Alias for asOfDate")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        String tenantId = requireTenantFromToken();
        requireText(productExternalId, "productExternalId");
        requireText(metricCode, "metricCode");
        String resolvedCurrency = (currencyCode != null && !currencyCode.isBlank()) ? currencyCode : currency;
        if (resolvedCurrency == null || !CURRENCY_PATTERN.matcher(resolvedCurrency.trim()).matches()) {
            throw invalidQuery("currencyCode must be three upper-case letters");
        }
        LocalDate resolvedAsOf = asOfDate != null ? asOfDate : asOf;
        return ApiResponse.success(service.resolve(
                tenantId, productExternalId.trim(), metricCode.trim(), resolvedCurrency.trim(), resolvedAsOf));
    }

    @GetMapping("/{uuid}")
    @Operation(summary = "GetRateTierSchedule",
            description = "Returns a rate-tier schedule by UUID strictly within the caller's tenant. Cross-tenant returns 404.")
    public ApiResponse<RateTierScheduleDto> getByUuid(@PathVariable String uuid) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(service.getByUuid(tenantId, uuid));
    }

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateRateTier",
            description = "Deterministically evaluates an estimated usage quantity against an explicit scheduleUuid or active schedule in the caller's tenant, returning PriceElements, tier breakdowns, and SHA-256 traceDigest.")
    public ApiResponse<RateTierEvaluationResponse> evaluate(@Valid @RequestBody EvaluateRateTierRequest request) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(service.evaluate(tenantId, request));
    }

    private static String requireTenantFromToken() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw tenantRequired();
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw tenantRequired();
        }
        return tid.trim();
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token",
                HttpStatus.FORBIDDEN, RateTierService.TENANT_REQUIRED_CODE);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw invalidQuery(name + " is required");
        }
    }

    private static BusinessException invalidQuery(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, RateTierService.QUERY_INVALID_CODE);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> badParameter(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Parameter " + e.getName() + " must be an ISO date (YYYY-MM-DD)",
                RateTierService.QUERY_INVALID_CODE,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed rate tier request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
