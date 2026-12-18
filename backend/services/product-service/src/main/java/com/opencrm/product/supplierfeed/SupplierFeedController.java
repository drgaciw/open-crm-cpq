package com.opencrm.product.supplierfeed;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedApplyResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.FeedPreviewResultDto;
import com.opencrm.product.supplierfeed.SupplierFeedDtos.StageAndEvaluatePayload;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-1066 (N4.1..N4.2) REST API for supplier feed staging preview and idempotent atomic draft apply.
 *
 * <p>All write routes under {@code /api/v1/catalog/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/catalog/supplier-feeds")
public class SupplierFeedController {

    private final SupplierFeedStagingService service;

    public SupplierFeedController(SupplierFeedStagingService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    public ResponseEntity<ApiResponse<FeedPreviewResultDto>> previewFeed(
            @RequestBody StageAndEvaluatePayload payload) {
        return ResponseEntity.ok(ApiResponse.success(service.previewFeed(payload.feed(), payload.catalogState())));
    }

    @PostMapping("/apply-draft")
    public ResponseEntity<ApiResponse<FeedApplyResultDto>> applyToDraft(
            @RequestBody StageAndEvaluatePayload payload) {
        return ResponseEntity.ok(ApiResponse.success(service.applyToDraft(payload.feed(), payload.catalogState())));
    }
}
