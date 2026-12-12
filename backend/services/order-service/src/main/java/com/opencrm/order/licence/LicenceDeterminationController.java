package com.opencrm.order.licence;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.UUID;

/**
 * Feature-gated REST controller for DRG-495 export licence determination and clearance.
 *
 * <p>Strictly registered ONLY when {@code opencrm.saga.enabled=true} so {@code order-service} remains
 * zero-controller under the default {@code opencrm.saga.enabled=false} hold.
 */
@RestController
@RequestMapping(LicenceDeterminationSecurityConfiguration.BASE_PATH)
@ConditionalOnProperty(name = "opencrm.saga.enabled", havingValue = "true")
public class LicenceDeterminationController {

    private final LicenseDeterminationService licenseDeterminationService;

    public LicenceDeterminationController(LicenseDeterminationService licenseDeterminationService) {
        this.licenseDeterminationService = licenseDeterminationService;
    }

    @GetMapping("/{orderId}/licence")
    public ApiResponse<OrderLicenceDetermination> getLicenceRequirement(@PathVariable("orderId") UUID orderId) {
        String tenantId = requireVerifiedTenant();
        return ApiResponse.success(licenseDeterminationService.getLicenseRequirement(tenantId, orderId));
    }

    @PostMapping("/{orderId}/licence/determine")
    public ApiResponse<OrderLicenceDetermination> determineLicence(
            @PathVariable("orderId") UUID orderId,
            @RequestBody DetermineLicencePayload payload) {
        String tenantId = requireVerifiedTenant();
        if (payload == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        return ApiResponse.success(licenseDeterminationService.determineLicense(
                tenantId,
                orderId,
                payload.sagaId(),
                payload.destinationCountry(),
                payload.items()
        ));
    }

    @PostMapping("/{orderId}/licence/clear")
    public ApiResponse<OrderLicenceDetermination> recordClearance(
            @PathVariable("orderId") UUID orderId,
            @RequestBody ClearLicencePayload payload) {
        String tenantId = requireVerifiedTenant();
        String verifiedActor = requireVerifiedHumanActor();
        if (payload == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        return ApiResponse.success(licenseDeterminationService.recordLicenceClearance(
                tenantId,
                orderId,
                payload.licenceReference(),
                verifiedActor
        ));
    }

    @ExceptionHandler(LicenceDeterminationNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(LicenceDeterminationNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("Licence determination not found", "LICENCE_DETERMINATION_NOT_FOUND", null));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage(), "INVALID_LICENCE_REQUEST", null));
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<ApiResponse<Void>> handleConflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error(ex.getMessage(), "LICENCE_STATE_CONFLICT", null));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleForbidden(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error(ex.getMessage(), "LICENCE_ACCESS_DENIED", null));
    }

    private static String requireVerifiedTenant() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String tid = jwt.getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                return tid.trim();
            }
        }
        throw new AccessDeniedException("Verified JWT tenant claim (tid) is required");
    }

    private static String requireVerifiedHumanActor() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new AccessDeniedException("Verified human actor is required for licence clearance"));
        if (user.getUserId() == null || user.getUserId().isBlank()) {
            throw new AccessDeniedException("Verified human actor is required for licence clearance");
        }
        return "user:" + user.getUserId().trim();
    }

    public record DetermineLicencePayload(
            UUID sagaId,
            String destinationCountry,
            List<LicenceItem> items) {
    }

    public record ClearLicencePayload(String licenceReference) {
    }
}
