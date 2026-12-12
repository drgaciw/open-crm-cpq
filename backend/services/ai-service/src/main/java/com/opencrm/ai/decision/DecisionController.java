package com.opencrm.ai.decision;

import com.opencrm.ai.decision.DecisionModels.CreateRubricDraftCommand;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationRequest;
import com.opencrm.ai.decision.DecisionModels.DecisionEvaluationResult;
import com.opencrm.ai.decision.DecisionModels.RollbackRubricCommand;
import com.opencrm.ai.decision.DecisionModels.RubricVersionRecord;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-1069 / DRG-1070 / DRG-1071 fail-closed decision rubric &amp; evaluation REST API.
 *
 * <p>Disabled by default per ADR-015 ({@code opencrm.jev.decision-service.enabled=false});
 * fails closed with HTTP {@code 403 DECISION_SERVICE_DISABLED} until explicitly enabled.</p>
 */
@RestController
@RequestMapping(DecisionController.PATH)
public class DecisionController {

    public static final String PATH = "/api/v1/ai/decisions";
    public static final String DECISION_SERVICE_DISABLED = "DECISION_SERVICE_DISABLED";

    private final DecisionRubricService rubricService;
    private final DecisionEvaluationService evaluationService;
    private final boolean enabled;

    public DecisionController(
            DecisionRubricService rubricService,
            DecisionEvaluationService evaluationService,
            @Value("${opencrm.jev.decision-service.enabled:false}") boolean enabled) {
        this.rubricService = rubricService;
        this.evaluationService = evaluationService;
        this.enabled = enabled;
    }

    @PostMapping("/rubrics")
    public ResponseEntity<ApiResponse<RubricVersionRecord>> createDraft(
            @RequestBody CreateRubricDraftCommand command) {
        requireEnabled();
        String tenantId = requireTenant();
        String actorId = requireActor();
        RubricVersionRecord created = rubricService.createDraft(
                tenantId, actorId, command.definition(), command.capabilityProfile(), command.parentVersionId());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Decision rubric draft created"));
    }

    @GetMapping("/rubrics/{rubricKey}")
    public ResponseEntity<ApiResponse<List<RubricVersionRecord>>> listVersions(@PathVariable String rubricKey) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(rubricService.listVersions(requireTenant(), rubricKey)));
    }

    @PostMapping("/rubrics/{id}/test")
    public ResponseEntity<ApiResponse<RubricVersionRecord>> markTested(@PathVariable UUID id) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(rubricService.markTested(requireTenant(), id)));
    }

    @PostMapping("/rubrics/{id}/approve")
    public ResponseEntity<ApiResponse<RubricVersionRecord>> approve(@PathVariable UUID id) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(
                rubricService.approve(requireTenant(), id, requireActor())));
    }

    @PostMapping("/rubrics/{id}/activate")
    public ResponseEntity<ApiResponse<RubricVersionRecord>> activate(@PathVariable UUID id) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(rubricService.activate(requireTenant(), id)));
    }

    @PostMapping("/rubrics/{rubricKey}/rollback")
    public ResponseEntity<ApiResponse<RubricVersionRecord>> rollback(
            @PathVariable String rubricKey,
            @RequestBody RollbackRubricCommand command) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(
                rubricService.rollback(requireTenant(), rubricKey, command.targetVersionNumber())));
    }

    @PostMapping("/evaluate")
    public ResponseEntity<ApiResponse<DecisionEvaluationResult>> evaluate(
            @RequestBody DecisionEvaluationRequest request) {
        requireEnabled();
        return ResponseEntity.ok(ApiResponse.success(
                evaluationService.evaluate(requireTenant(), request)));
    }

    private void requireEnabled() {
        if (!enabled) {
            throw new BusinessException("Decision service is disabled by default (ADR-015)",
                    HttpStatus.FORBIDDEN, DECISION_SERVICE_DISABLED);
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

    @ExceptionHandler(DecisionValidationException.class)
    ResponseEntity<ApiResponse<List<DecisionModels.ValidationError>>> handleValidation(DecisionValidationException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(ApiResponse.<List<DecisionModels.ValidationError>>builder()
                        .success(false)
                        .message(ex.getMessage())
                        .errorCode(ex.getErrorCode())
                        .data(ex.getErrors())
                        .build());
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(ApiResponse.error(ex.getMessage(), ex.getErrorCode(), null));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(ex.getMessage(), "RESOURCE_NOT_FOUND", null));
    }
}
