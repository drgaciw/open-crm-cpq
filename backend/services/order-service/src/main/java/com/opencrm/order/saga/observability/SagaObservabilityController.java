package com.opencrm.order.saga.observability;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.order.saga.model.SagaState;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDashboardResponse;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaDetailDto;
import com.opencrm.order.saga.observability.SagaObservabilityDtos.SagaManualActionRequest;
import com.opencrm.order.saga.persistence.SagaNotFoundException;
import com.opencrm.order.saga.persistence.SagaOptimisticLockException;
import com.opencrm.order.saga.persistence.SagaTenantMismatchException;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.ConcurrencyFailureException;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

/**
 * Feature-gated REST API for the DRG-507 ({@code SAGA-03}) saga observability dashboard and manual ops interventions.
 *
 * <p>Strictly registered ONLY when {@code opencrm.saga.enabled=true} so {@code order-service} remains zero-controller
 * under the default {@code opencrm.saga.enabled=false} hold (G03).
 */
@RestController
@RequestMapping(SagaObservabilitySecurityConfiguration.BASE_PATH)
@ConditionalOnProperty(name = "opencrm.saga.enabled", havingValue = "true")
public class SagaObservabilityController {

    private final SagaObservabilityService service;

    public SagaObservabilityController(SagaObservabilityService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<SagaDashboardResponse> listSagas(
            @RequestParam(name = "state", required = false) SagaState state,
            @RequestParam(name = "stuckOnly", defaultValue = "false") boolean stuckOnly
    ) {
        String tenantId = requireVerifiedTenant();
        return ApiResponse.success(service.listSagas(tenantId, state, stuckOnly));
    }

    @GetMapping("/{sagaId}")
    public ApiResponse<SagaDetailDto> getSagaDetail(@PathVariable("sagaId") UUID sagaId) {
        String tenantId = requireVerifiedTenant();
        return ApiResponse.success(service.getSagaDetail(tenantId, sagaId));
    }

    @PostMapping("/{sagaId}/resume")
    public ApiResponse<SagaDetailDto> resumeSaga(
            @PathVariable("sagaId") UUID sagaId,
            @RequestBody(required = false) SagaManualActionRequest request
    ) {
        String tenantId = requireVerifiedTenant();
        String actorId = requireVerifiedHumanActor();
        String reason = request != null ? request.reason() : null;
        return ApiResponse.success(service.manualResume(tenantId, sagaId, actorId, reason));
    }

    @PostMapping("/{sagaId}/compensate")
    public ApiResponse<SagaDetailDto> compensateSaga(
            @PathVariable("sagaId") UUID sagaId,
            @RequestBody(required = false) SagaManualActionRequest request
    ) {
        String tenantId = requireVerifiedTenant();
        String actorId = requireVerifiedHumanActor();
        String reason = request != null ? request.reason() : null;
        return ApiResponse.success(service.manualCompensate(tenantId, sagaId, actorId, reason));
    }

    @ExceptionHandler({SagaNotFoundException.class, SagaTenantMismatchException.class})
    ResponseEntity<ApiResponse<Void>> handleNotFound(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("Saga not found", "SAGA_NOT_FOUND", null));
    }

    @ExceptionHandler({IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ex.getMessage(), "INVALID_SAGA_REQUEST", null));
    }

    @ExceptionHandler({IllegalStateException.class, SagaOptimisticLockException.class})
    ResponseEntity<ApiResponse<Void>> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error(ex.getMessage(), "SAGA_STATE_CONFLICT", null));
    }

    /**
     * A participant reply or sweep changed the saga while this SERIALIZABLE action was running (SQLSTATE 40001).
     * The action rolled back, so the operator can review the new state and try again.
     */
    @ExceptionHandler(ConcurrencyFailureException.class)
    ResponseEntity<ApiResponse<Void>> handleConcurrentUpdate(ConcurrencyFailureException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("The saga changed while this action was running. Refresh and try again.",
                        "SAGA_CONCURRENT_UPDATE", null));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleForbidden(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error(ex.getMessage(), "SAGA_ACCESS_DENIED", null));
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
        Caller caller = SecurityUtils.getCurrentCaller()
                .filter(Caller.User.class::isInstance)
                .orElseThrow(() -> new AccessDeniedException("An authenticated user token is required for manual saga actions"));
        if (caller.actorId() == null || caller.actorId().isBlank()) {
            throw new AccessDeniedException("Authenticated operator actor id is missing");
        }
        return caller.actorId().trim();
    }
}
