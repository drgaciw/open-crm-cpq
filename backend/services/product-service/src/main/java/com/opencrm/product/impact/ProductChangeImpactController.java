package com.opencrm.product.impact;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewDto;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewRequest;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelAdoptionResultDto;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelEvaluationRequest;
import com.opencrm.product.impact.ChangeImpactDtos.LaunchReadinessRequest;
import com.opencrm.product.impact.ChangeImpactDtos.LaunchReadinessResultDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-1063 (N1.1..N1.2, A8.1..A8.3) REST endpoints for product change-impact preview, launch readiness gating,
 * and adoption funnel analysis.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/impact")
public class ProductChangeImpactController {

    private final ProductChangeImpactService service;

    public ProductChangeImpactController(ProductChangeImpactService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    public ResponseEntity<ApiResponse<ChangeImpactPreviewDto>> previewChangeImpact(
            @RequestBody ChangeImpactPreviewRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.previewChangeImpact(request)));
    }

    @PostMapping("/launch-readiness")
    public ResponseEntity<ApiResponse<LaunchReadinessResultDto>> evaluateLaunchReadiness(
            @RequestBody LaunchReadinessRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.evaluateLaunchReadiness(
                request.releaseId(), request.proposalRankScore(), request.productOwner(), request.scopes())));
    }

    @PostMapping("/adoption-funnel")
    public ResponseEntity<ApiResponse<FunnelAdoptionResultDto>> evaluateAdoptionFunnel(
            @RequestBody FunnelEvaluationRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.evaluateAdoptionFunnel(request)));
    }
}
