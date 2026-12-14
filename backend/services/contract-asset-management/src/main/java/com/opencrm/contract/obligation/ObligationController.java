package com.opencrm.contract.obligation;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-463 / BC-07-06. Every route needs the {@code Admin} app role ({@link ObligationSecurityConfiguration}). Tenant
 * and actor come from the verified token only; without a GUID {@code tid} every route is 403. No gateway route is
 * registered and the routes are not rate limited, so these endpoints are not released.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Contract/Asset Management", description = "Contractual obligation tracking")
public class ObligationController {

    private final ObligationService obligations;

    public ObligationController(ObligationService obligations) {
        this.obligations = obligations;
    }

    @PostMapping("/contracts/{contractId}/obligations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "RecordObligation")
    public ApiResponse<ObligationDto> record(@PathVariable UUID contractId,
                                             @RequestBody RecordObligationRequest request) {
        return ApiResponse.success(obligations.record(tenantFromToken(), actor(), contractId, request));
    }

    @GetMapping("/contracts/{contractId}/obligations")
    @Operation(summary = "List a contract's obligations")
    public ApiResponse<List<ObligationDto>> list(@PathVariable UUID contractId) {
        return ApiResponse.success(obligations.list(tenantFromToken(), contractId));
    }

    @PostMapping("/obligations/{obligationId}:fulfil")
    @Operation(summary = "FulfilObligation")
    public ApiResponse<ObligationDto> fulfil(@PathVariable UUID obligationId) {
        return ApiResponse.success(obligations.fulfil(tenantFromToken(), actor(), obligationId));
    }

    private static UUID tenantFromToken() {
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                try {
                    return UUID.fromString(tid);
                } catch (IllegalArgumentException ignored) {
                    // falls through to the refusal below
                }
            }
        }
        throw tenantRequired();
    }

    private static String actor() {
        return SecurityUtils.getCurrentCaller().map(caller -> caller.actorId()).orElseThrow(ObligationController::tenantRequired);
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }
}
