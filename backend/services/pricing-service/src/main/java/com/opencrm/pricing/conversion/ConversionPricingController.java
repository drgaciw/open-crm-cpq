package com.opencrm.pricing.conversion;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingRequest;
import com.opencrm.pricing.conversion.ConversionPricingDtos.ConversionPricingResponse;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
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
 * DRG-573 deterministic on-prem-to-SaaS conversion pricing REST API.
 *
 * <p>{@code POST /evaluate} performs read-only evaluation (and read-only ledger conflict check when
 * {@code creditRef}s are supplied). {@code POST /consume} atomically claims conversion credits in the
 * shared V23 ledger using verified JWT tenant ({@code tid}) and caller actor identity (ADR-016).
 * RBAC is enforced by {@link ConversionPricingSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(ConversionPricingController.PATH)
@RequiredArgsConstructor
@Tag(name = "Conversion Pricing", description = "Deterministic on-prem to SaaS conversion pricing evaluation and credit settlement (DRG-573)")
public class ConversionPricingController {

    public static final String PATH = "/api/v1/pricing/conversions";

    private final ConversionPricingService service;

    @PostMapping("/evaluate")
    @Operation(summary = "EvaluateConversionPricing",
            description = "Deterministically evaluates conversion pricing with pinned quantityMappingRatio, explicit SPEND_PARITY/TARGET_LIST_LESS_DISCOUNT basis, opt-in credit stack, credit-transfer snapshot validation, and SHA-256 traceDigest. Never consumes credits.")
    public ApiResponse<ConversionPricingResponse> evaluate(@Valid @RequestBody ConversionPricingRequest request) {
        return ApiResponse.success(
                service.evaluateForTenant(resolveVerifiedTenantId(), request),
                "Conversion pricing evaluated");
    }

    @PostMapping("/consume")
    @Operation(summary = "ConsumeConversionCredits",
            description = "Evaluates conversion pricing and atomically claims every positive credit entry in the shared V23 migration_credit_consumptions ledger within the caller's verified JWT tenant.")
    public ApiResponse<ConversionPricingResponse> consume(@Valid @RequestBody ConversionPricingRequest request) {
        String tenantId = requireVerifiedTenantId();
        String actorId = requireVerifiedActorId();
        return ApiResponse.success(
                service.consumeCredits(tenantId, actorId, request),
                "Conversion credits consumed");
    }

    private static String resolveVerifiedTenantId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                return tid.trim();
            }
        }
        return null;
    }

    private static String requireVerifiedTenantId() {
        String tenantId = resolveVerifiedTenantId();
        if (tenantId == null) {
            throw new BusinessException(
                    "Verified tenant identity is required to consume conversion credits",
                    HttpStatus.FORBIDDEN,
                    MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
        }
        return tenantId;
    }

    private static String requireVerifiedActorId() {
        String actorId = SecurityUtils.getCurrentCaller()
                .filter(caller -> !(caller instanceof Caller.Service svc)
                        || (svc.clientId() != null && !svc.clientId().isBlank()))
                .map(Caller::actorId)
                .filter(id -> !MigrationCreditConsumptionLedger.isForbiddenActor(id))
                .map(String::trim)
                .orElse(null);
        if (actorId == null) {
            throw new BusinessException(
                    "Verified actor identity is required to consume conversion credits",
                    HttpStatus.FORBIDDEN,
                    MigrationCreditConsumptionLedger.ERR_IDENTITY_REQUIRED);
        }
        return actorId;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed conversion pricing request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
