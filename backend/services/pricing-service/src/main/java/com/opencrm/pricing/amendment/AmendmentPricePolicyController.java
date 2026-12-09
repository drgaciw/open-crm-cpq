package com.opencrm.pricing.amendment;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyRequest;
import com.opencrm.pricing.amendment.AmendmentPricePolicyDtos.AmendmentPricePolicyResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-550 deterministic amendment price policy REST API.
 *
 * <p>Stateless read-only evaluation endpoint. RBAC is enforced by
 * {@link AmendmentPricePolicySecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(AmendmentPricePolicyController.PATH)
@RequiredArgsConstructor
@Tag(name = "Amendment Price Policy", description = "Deterministic amendment price policy evaluation (DRG-550)")
public class AmendmentPricePolicyController {

    public static final String PATH = "/api/v1/pricing/amendments";

    private final AmendmentPricePolicyService service;

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateAmendmentPricePolicy",
            description = "Deterministically evaluates RETAIN_CONTRACTED, LIST, or OVERRIDE amendment price policy with NO_CREDIT/NO_FEE defaults, fail-closed approval verification on OVERRIDE, ISO 4217 currency rounding, and SHA-256 traceDigest.")
    public ApiResponse<AmendmentPricePolicyResponse> evaluate(@Valid @RequestBody AmendmentPricePolicyRequest request) {
        return ApiResponse.success(
                service.evaluate(request, extractTenantFromToken()),
                "Amendment price policy evaluated");
    }

    private static String extractTenantFromToken() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt) {
            String tid = jwt.getToken().getClaimAsString("tid");
            return (tid == null || tid.isBlank()) ? null : tid.trim();
        }
        return null;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed amendment price policy request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
