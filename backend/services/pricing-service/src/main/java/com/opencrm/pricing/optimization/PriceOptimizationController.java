package com.opencrm.pricing.optimization;

import com.opencrm.common.dto.ApiResponse;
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

/** Advisory price optimization (DRG-440). {@code Admin} only ({@link PriceOptimizationSecurityConfiguration}). */
@RestController
@RequestMapping(PriceOptimizationController.PATH)
@RequiredArgsConstructor
@Tag(name = "Price Optimization", description = "Advisory price recommendations; never authoritative")
public class PriceOptimizationController {

    static final String PATH = "/api/v1/pricing/optimize";

    private final PriceOptimizationService service;

    @PostMapping
    @Operation(summary = "Recommend prices (advisory)",
            description = "Admin only. Recommends a unit price inside the guidance band beside the current price. "
                    + "Applies nothing; records the advice and model version in the BC-20 audit trail.")
    public ApiResponse<PriceOptimizationResponse> optimize(@Valid @RequestBody PriceOptimizationRequest request) {
        return ApiResponse.success(service.optimize(request), "Advisory recommendation");
    }

    /** Malformed JSON, a bad date or an unknown field: 400, rather than the module handler's generic 500. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed price optimization request", "MALFORMED_REQUEST", MDC.get("traceId")));
    }
}
