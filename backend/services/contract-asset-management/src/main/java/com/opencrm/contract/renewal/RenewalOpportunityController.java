package com.opencrm.contract.renewal;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * DRG-462 / BC-07-05 REST API. Fail-closed {@code Admin} role ({@link RenewalOpportunitySecurityConfiguration});
 * tenant and actor are derived strictly from the verified JWT {@code tid} / caller claims (never headers or body).
 * DTO-only boundary per ADR-006; no gateway route registered.
 */
@RestController
@RequestMapping("/api/v1/contracts")
@Tag(name = "Contract/Asset Management", description = "Renewal candidates and renewal opportunity creation")
public class RenewalOpportunityController {

    private final RenewalOpportunityService renewalOpportunities;

    public RenewalOpportunityController(RenewalOpportunityService renewalOpportunities) {
        this.renewalOpportunities = renewalOpportunities;
    }

    @GetMapping("/renewal-candidates")
    @Operation(summary = "GetRenewalCandidates")
    public ApiResponse<List<RenewalCandidateDto>> getRenewalCandidates(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate windowStart,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate windowEnd) {
        UUID tenantId = tenantFromToken();
        return ApiResponse.success(renewalOpportunities.getRenewalCandidates(tenantId, windowStart, windowEnd));
    }

    @PostMapping("/{contractId}/renewal-opportunity")
    @Operation(summary = "CreateRenewalOpportunity")
    public ResponseEntity<ApiResponse<RenewalOpportunityDto>> createRenewalOpportunity(
            @PathVariable UUID contractId,
            @RequestBody(required = false) CreateRenewalOpportunityRequest request) {
        UUID tenantId = tenantFromToken();
        String actor = actor();
        RenewalOpportunityDto dto = renewalOpportunities.createRenewalOpportunity(tenantId, actor, contractId, request);
        HttpStatus status = dto.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.success(dto));
    }

    private static UUID tenantFromToken() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                try {
                    return UUID.fromString(tid);
                } catch (IllegalArgumentException ignored) {
                    // falls through to TENANT_REQUIRED refusal
                }
            }
        }
        throw tenantRequired();
    }

    private static String actor() {
        return SecurityUtils.getCurrentCaller()
                .map(caller -> caller.actorId())
                .orElseThrow(RenewalOpportunityController::tenantRequired);
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }
}
