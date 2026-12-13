package com.opencrm.ai.decision;

import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationReport;
import com.opencrm.ai.decision.OutcomeValidationModels.OutcomeValidationRequest;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationReport;
import com.opencrm.ai.decision.RubricSimulationModels.RubricSimulationRequest;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-1072 (Decision N4: Rubric Simulation) &amp; DRG-1073 (Decision N5: Outcome Validation) REST API.
 *
 * <p>Mounted under {@code /api/v1/ai/decisions} (guarded by {@code DECISION_AUTHORS}: {@code DealDesk} and
 * {@code Admin}) and disabled by default per ADR-015 ({@code opencrm.jev.decision-service.enabled=false}),
 * failing closed with HTTP {@code 403 DECISION_SERVICE_DISABLED}.</p>
 */
@RestController
@RequestMapping(DecisionController.PATH)
public class DecisionGovernanceController {

    private final RubricSimulationService simulationService;
    private final OutcomeValidationService outcomeValidationService;
    private final boolean enabled;

    public DecisionGovernanceController(
            RubricSimulationService simulationService,
            OutcomeValidationService outcomeValidationService,
            @Value("${opencrm.jev.decision-service.enabled:false}") boolean enabled) {
        this.simulationService = simulationService;
        this.outcomeValidationService = outcomeValidationService;
        this.enabled = enabled;
    }

    @PostMapping("/simulations")
    public ResponseEntity<ApiResponse<RubricSimulationReport>> simulateRubric(
            @RequestBody RubricSimulationRequest request) {
        requireEnabled();
        String tenantId = requireTenant();
        String actorId = requireActor();
        RubricSimulationReport report = simulationService.simulate(tenantId, actorId, request);
        return ResponseEntity.ok(ApiResponse.success(report, "Offline rubric simulation completed"));
    }

    @PostMapping("/outcomes/validate")
    public ResponseEntity<ApiResponse<OutcomeValidationReport>> validateOutcomes(
            @RequestBody OutcomeValidationRequest request) {
        requireEnabled();
        String tenantId = requireTenant();
        String actorId = requireActor();
        OutcomeValidationReport report = outcomeValidationService.validate(tenantId, actorId, request);
        return ResponseEntity.ok(ApiResponse.success(report, "Business outcome validation completed"));
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new BusinessException("Decision service is disabled by default (ADR-015)",
                    HttpStatus.FORBIDDEN, DecisionController.DECISION_SERVICE_DISABLED);
        }
    }

    private static String requireTenant() {
        String tenantId = SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> t != null && !t.isBlank())
                .orElse(null);
        if (tenantId == null) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, DecisionRubricService.TENANT_REQUIRED);
        }
        return tenantId.strip();
    }

    private static String requireActor() {
        String actorId = SecurityUtils.getCurrentUser()
                .map(UserContext::getUserId)
                .filter(u -> u != null && !u.isBlank())
                .orElse(null);
        if (actorId == null) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, DecisionRubricService.ACTOR_REQUIRED);
        }
        return actorId.strip();
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(ApiResponse.error(ex.getMessage(), ex.getErrorCode(), null));
    }
}
