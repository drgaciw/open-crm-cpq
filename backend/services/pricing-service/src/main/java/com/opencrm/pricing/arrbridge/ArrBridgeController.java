package com.opencrm.pricing.arrbridge;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationRequest;
import com.opencrm.pricing.arrbridge.ArrBridgeDtos.ArrBridgeEvaluationResponse;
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
 * DRG-575 read-only 6-component ARR bridge evaluation REST API.
 *
 * <p>Stateless read-only calculator (0 Flyway, zero CRM push). RBAC is enforced by
 * {@link ArrBridgeSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(ArrBridgeController.PATH)
@RequiredArgsConstructor
@Tag(name = "ARR Bridge", description = "Deterministic 6-component ARR bridge decomposition per change line (DRG-575)")
public class ArrBridgeController {

    public static final String PATH = "/api/v1/pricing/arr-bridge";

    private final ArrBridgeCalculatorService service;

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateArrBridge",
            description = "Deterministically evaluates 6-component ARR bridge (base, priceEffect, qtyEffect, crossSell, conversion, churn) in line currency without CRM push.")
    public ApiResponse<ArrBridgeEvaluationResponse> evaluate(@Valid @RequestBody ArrBridgeEvaluationRequest request) {
        return ApiResponse.success(service.evaluate(request), "ARR bridge evaluated");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed ARR bridge request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
