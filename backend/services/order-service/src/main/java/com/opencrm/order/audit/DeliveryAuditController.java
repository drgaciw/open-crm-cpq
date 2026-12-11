package com.opencrm.order.audit;

import com.opencrm.common.dto.ApiResponse;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.UUID;

/**
 * Feature-gated read-only REST controller exposing append-only order delivery audit entries (DRG-468).
 *
 * <p>Strictly registered ONLY when {@code opencrm.saga.enabled=true} so {@code order-service} remains
 * zero-controller under the default {@code opencrm.saga.enabled=false} hold (DEC-036).
 */
@RestController
@RequestMapping(DeliveryAuditSecurityConfiguration.BASE_PATH)
@ConditionalOnProperty(name = "opencrm.saga.enabled", havingValue = "true")
public class DeliveryAuditController {

    private final DeliveryAuditService deliveryAuditService;

    public DeliveryAuditController(DeliveryAuditService deliveryAuditService) {
        this.deliveryAuditService = deliveryAuditService;
    }

    @GetMapping("/{orderId}/delivery-audit")
    public ApiResponse<List<DeliveryAuditEntry>> getDeliveryAudit(@PathVariable("orderId") UUID orderId) {
        String tenantId = requireVerifiedTenant();
        return ApiResponse.success(deliveryAuditService.listOrderAudit(tenantId, orderId));
    }

    @ExceptionHandler(OrderNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(OrderNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("Order not found", "ORDER_NOT_FOUND", null));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage(), "INVALID_DELIVERY_AUDIT_REQUEST", null));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleForbidden(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error(ex.getMessage(), "DELIVERY_AUDIT_ACCESS_DENIED", null));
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
}
