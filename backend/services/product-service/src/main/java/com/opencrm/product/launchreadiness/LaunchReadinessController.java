package com.opencrm.product.launchreadiness;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.DriftInvalidationResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromoteScopesRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.PromotionResultDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ScopeReadinessEvaluationDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.ScopeReadinessRequest;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerdictAuditDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerdictBindingCheckDto;
import com.opencrm.product.launchreadiness.LaunchReadinessDtos.VerifyVerdictBindingRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DRG-1064 (N2.1..N2.2) REST API for channel/market launch readiness, atomic promotion, and drift invalidation.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/launch-readiness")
public class LaunchReadinessController {

    private final LaunchReadinessService service;

    public LaunchReadinessController(LaunchReadinessService service) {
        this.service = service;
    }

    @PostMapping("/evaluate")
    public ResponseEntity<ApiResponse<ScopeReadinessEvaluationDto>> evaluateScope(
            @RequestBody ScopeReadinessRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.evaluateScope(request)));
    }

    @PostMapping("/promote")
    public ResponseEntity<ApiResponse<PromotionResultDto>> promoteRelease(
            @RequestBody PromoteScopesRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.promoteRelease(request)));
    }

    @PostMapping("/drift")
    public ResponseEntity<ApiResponse<DriftInvalidationResultDto>> handleDigestDrift(
            @RequestBody DriftInvalidationRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.handleDigestDrift(request)));
    }

    @PostMapping("/verify-binding")
    public ResponseEntity<ApiResponse<VerdictBindingCheckDto>> verifyVerdictBinding(
            @RequestBody VerifyVerdictBindingRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.verifyVerdictBinding(request)));
    }

    @GetMapping("/releases/{releaseId}/verdicts")
    public ResponseEntity<ApiResponse<List<VerdictAuditDto>>> listVerdictHistory(@PathVariable String releaseId) {
        return ResponseEntity.ok(ApiResponse.success(service.listVerdictHistory(releaseId)));
    }
}
