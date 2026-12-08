package com.opencrm.crm.reforecast;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastRequest;
import com.opencrm.crm.reforecast.AmendmentReforecastDtos.ReforecastResponse;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-600 amendment CRM re-forecast API mounted under {@code /api/v1/deals/reforecast}
 * to align with CRM commercial route authorization.
 */
@RestController
@RequestMapping(AmendmentReforecastController.PATH)
@RequiredArgsConstructor
public class AmendmentReforecastController {

    public static final String PATH = "/api/v1/deals/reforecast";

    private final AmendmentReforecastService service;
    private final CurrentActor currentActor;

    @PostMapping("/preview")
    public ApiResponse<ReforecastResponse> preview(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestBody ReforecastRequest request) {
        String tenantId = requireTenant(jwt);
        return ApiResponse.success(service.preview(tenantId, currentActor.id(), request));
    }

    @PostMapping("/trigger")
    public ApiResponse<ReforecastResponse> trigger(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestBody ReforecastRequest request) {
        String tenantId = requireTenant(jwt);
        return ApiResponse.success(service.trigger(tenantId, currentActor.id(), request));
    }

    private static String requireTenant(Jwt jwt) {
        if (jwt == null) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN,
                    AmendmentReforecastService.TENANT_REQUIRED);
        }
        String tid = jwt.getClaimAsString("tid");
        if (tid == null || tid.isBlank()) {
            throw new BusinessException("Tenant is required", HttpStatus.FORBIDDEN,
                    AmendmentReforecastService.TENANT_REQUIRED);
        }
        return tid.trim();
    }
}
