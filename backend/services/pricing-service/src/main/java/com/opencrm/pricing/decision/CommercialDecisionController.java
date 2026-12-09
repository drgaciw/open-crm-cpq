package com.opencrm.pricing.decision;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.decision.CommercialDecisionDtos.CommercialDecisionSnapshotDto;
import com.opencrm.pricing.decision.CommercialDecisionDtos.ConfirmCommercialDecisionRequest;
import com.opencrm.pricing.decision.CommercialDecisionDtos.DigestVerificationDto;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

/**
 * DRG-612 commercial decision confirmation and verification REST API.
 *
 * <p>Tenant ({@code tid}) and actor ({@code oid}/{@code sub}) are extracted exclusively from the
 * verified JWT token. RBAC is enforced by {@link CommercialDecisionSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(CommercialDecisionController.PATH)
@RequiredArgsConstructor
@Tag(name = "Commercial Decisions", description = "Pricing-owned append-only commercial decision confirmation store (DRG-612)")
public class CommercialDecisionController {

    public static final String PATH = "/api/v1/pricing/decisions";
    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    private final CommercialDecisionSnapshotService service;

    @PostMapping("/confirm")
    @Operation(summary = "ConfirmCommercialDecision",
            description = "Idempotently confirms an immutable commercial decision snapshot in the caller's tenant. Returns 201 on new confirmation, 200 on idempotent replay, 409 IDEMPOTENCY_CONFLICT on digest mismatch, and 422 PREVIEW_CANNOT_CONFIRM when previewOnly is true.")
    public ResponseEntity<ApiResponse<CommercialDecisionSnapshotDto>> confirm(
            @Valid @RequestBody ConfirmCommercialDecisionRequest request) {
        String tenantId = requireTenantFromToken();
        String actorId = requireActorFromToken();
        CommercialDecisionSnapshotDto dto = service.confirm(tenantId, actorId, request);
        HttpStatus status = dto.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.success(dto,
                dto.idempotentReplay() ? "Commercial decision snapshot replayed" : "Commercial decision snapshot confirmed"));
    }

    @GetMapping("/{id}")
    @Operation(summary = "GetCommercialDecision",
            description = "Reads a confirmed commercial decision snapshot strictly within the caller's tenant (cross-tenant returns 404).")
    public ApiResponse<CommercialDecisionSnapshotDto> getById(@PathVariable UUID id) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(service.getById(tenantId, id));
    }

    @PostMapping("/{id}/verify-digest")
    @Operation(summary = "VerifyCommercialDecisionDigest",
            description = "Recomputes the canonical SHA-256 snapshot digest from persisted fields and verifies integrity within the caller's tenant.")
    public ApiResponse<DigestVerificationDto> verifyDigest(@PathVariable UUID id) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(service.verifyDigest(tenantId, id));
    }

    private static JwtAuthenticationToken requireJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, CommercialDecisionSnapshotService.TENANT_REQUIRED);
        }
        return jwt;
    }

    private static String requireTenantFromToken() {
        JwtAuthenticationToken jwt = requireJwt();
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, CommercialDecisionSnapshotService.TENANT_REQUIRED);
        }
        return tid.trim();
    }

    private static String requireActorFromToken() {
        JwtAuthenticationToken jwt = requireJwt();
        String oid = jwt.getToken().getClaimAsString("oid");
        String candidate = (oid != null && !oid.isBlank()) ? oid : jwt.getToken().getSubject();
        if (candidate == null || candidate.isBlank()
                || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(candidate.trim())) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, CommercialDecisionSnapshotService.ACTOR_REQUIRED);
        }
        return candidate.trim();
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> badPathParam(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Invalid parameter: " + ex.getName(),
                "INVALID_PARAMETER",
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed commercial decision request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
