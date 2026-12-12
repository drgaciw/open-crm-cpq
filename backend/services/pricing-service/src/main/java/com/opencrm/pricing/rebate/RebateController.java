package com.opencrm.pricing.rebate;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.rebate.RebateDtos.AccrueRebateRequest;
import com.opencrm.pricing.rebate.RebateDtos.DefineRebateProgramRequest;
import com.opencrm.pricing.rebate.RebateDtos.PartnerRebateBalanceDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateAccrualDto;
import com.opencrm.pricing.rebate.RebateDtos.RebateProgramDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.UUID;

/**
 * DRG-499 (BC-16-04) Partner Rebate Programs, Idempotent Accruals, and Single-Currency Balance REST API.
 * Mounted under {@code /api/v1/pricing/rebates/**}, reusing the existing {@code /api/v1/pricing/**} gateway route.
 */
@RestController
@RequestMapping(RebateController.PATH)
@RequiredArgsConstructor
@Tag(name = "Partner Rebates", description = "Tenant-scoped partner rebate programs, accruals, and single-currency balances (DRG-499)")
public class RebateController {

    public static final String PATH = "/api/v1/pricing/rebates";
    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";

    private final RebateService rebateService;

    @PostMapping("/programs")
    @Operation(summary = "DefineRebateProgram")
    public ResponseEntity<ApiResponse<RebateProgramDto>> defineProgram(@RequestBody DefineRebateProgramRequest request) {
        String tenantId = requireTenantFromToken();
        String actorId = requireActorFromToken();
        RebateProgramDto created = rebateService.defineProgram(tenantId, actorId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Rebate program defined"));
    }

    @GetMapping("/programs")
    @Operation(summary = "ListRebatePrograms")
    public ApiResponse<List<RebateProgramDto>> listPrograms(@RequestParam(required = false) String partnerId) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(rebateService.listPrograms(tenantId, partnerId));
    }

    @GetMapping("/programs/{id}")
    @Operation(summary = "GetRebateProgram")
    public ApiResponse<RebateProgramDto> getProgram(@PathVariable UUID id) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(rebateService.getProgram(tenantId, id));
    }

    @PostMapping("/accruals")
    @Operation(summary = "AccrueRebate")
    public ResponseEntity<ApiResponse<RebateAccrualDto>> accrueRebate(@RequestBody AccrueRebateRequest request) {
        String tenantId = requireTenantFromToken();
        String actorId = requireActorFromToken();
        RebateAccrualDto result = rebateService.accrueRebate(tenantId, actorId, request);
        HttpStatus status = result.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .body(ApiResponse.success(result,
                        result.idempotentReplay() ? "Rebate accrual replayed" : "Rebate accrued"));
    }

    @GetMapping("/partners/{partnerId}/balance")
    @Operation(summary = "GetRebateBalance")
    public ApiResponse<PartnerRebateBalanceDto> getPartnerBalance(@PathVariable String partnerId) {
        String tenantId = requireTenantFromToken();
        return ApiResponse.success(rebateService.getPartnerBalance(tenantId, partnerId));
    }

    private static JwtAuthenticationToken requireJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, RebateService.TENANT_REQUIRED);
        }
        return jwt;
    }

    private static String requireTenantFromToken() {
        JwtAuthenticationToken jwt = requireJwt();
        String tid = jwt.getToken().getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw new BusinessException("Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN, RebateService.TENANT_REQUIRED);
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
                    HttpStatus.FORBIDDEN, RebateService.ACTOR_REQUIRED);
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
                "Malformed rebate request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
