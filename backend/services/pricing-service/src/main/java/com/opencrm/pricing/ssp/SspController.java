package com.opencrm.pricing.ssp;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "opencrm.pricing.ssp.enabled", havingValue = "true")
class SspController {
    static final String PATH = "/api/v1/pricing/ssp";
    private final SspResolver resolver;

    SspController(SspResolver resolver) {
        this.resolver = resolver;
    }

    @PostMapping(PATH + "/resolve")
    @Operation(summary = "Resolve Finance-approved standalone selling prices for BC-11",
            description = "Read-only batch for CFO, Admin or Internal.Invoke. Supply a pinned release and date. "
                    + "HTTP 409 holds the entire allocation on missing, ambiguous or mismatched evidence.")
    public ApiResponse<SspBasis> resolve(@Valid @RequestBody SspRequest request, Authentication authentication) {
        String tenant = authentication instanceof JwtAuthenticationToken jwt
                ? jwt.getToken().getClaimAsString("tid") : null;
        if (tenant == null || tenant.isBlank()) {
            throw new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return ApiResponse.success(resolver.resolve(tenant.trim(), request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> malformedRequest() {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed SSP request", "MALFORMED_REQUEST", MDC.get("traceId")));
    }
}
