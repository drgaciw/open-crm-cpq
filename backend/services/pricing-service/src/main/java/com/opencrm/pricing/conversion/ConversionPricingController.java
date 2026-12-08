package com.opencrm.pricing.conversion;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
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
 * DRG-573 deterministic on-prem-to-SaaS conversion pricing REST API.
 *
 * <p>Stateless read-only evaluation endpoint. RBAC is enforced by
 * {@link ConversionPricingSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(ConversionPricingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Conversion Pricing", description = "Deterministic on-prem to SaaS conversion pricing evaluation (DRG-573)")
public class ConversionPricingController {

    public static final String PATH = "/api/v1/pricing/conversions";

    private final ConversionPricingService service;

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateConversionPricing",
            description = "Deterministically evaluates conversion pricing with pinned quantityMappingRatio, explicit SPEND_PARITY/TARGET_LIST_LESS_DISCOUNT basis, opt-in credit stack, credit-transfer snapshot validation, and SHA-256 traceDigest.")
    public ApiResponse<ConversionPricingResponse> evaluate(@Valid @RequestBody ConversionPricingRequest request) {
        return ApiResponse.success(service.evaluate(request), "Conversion pricing evaluated");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed conversion pricing request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
