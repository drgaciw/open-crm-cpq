package com.opencrm.pricing.maintenance;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingRequest;
import com.opencrm.pricing.maintenance.MaintenancePricingDtos.MaintenancePricingResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-571 deterministic maintenance pricing REST API.
 *
 * <p>Stateless read-only evaluation endpoint. RBAC is enforced by
 * {@link MaintenancePricingSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(MaintenancePricingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Maintenance Pricing", description = "Deterministic maintenance pricing policy evaluation (DRG-571)")
public class MaintenancePricingController {

    public static final String PATH = "/api/v1/pricing/maintenance";

    private final MaintenancePricingService service;

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateMaintenancePricing",
            description = "Deterministically evaluates LICENCE_NET maintenance pricing across 5-rung precedence with SHA-256 traceDigest.")
    public ApiResponse<MaintenancePricingResponse> evaluate(@Valid @RequestBody MaintenancePricingRequest request) {
        return ApiResponse.success(service.evaluate(request), "Maintenance pricing evaluated");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed maintenance pricing request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
