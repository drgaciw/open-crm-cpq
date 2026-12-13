package com.opencrm.product.bundlesnapshot;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.BundleWritePath;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FreezeBundleSnapshotRequest;
import com.opencrm.product.bundlesnapshot.FrozenBundleDtos.FrozenBundleSnapshotDto;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-420 (A3.1..A3.3) REST endpoints for freezing and resolving immutable multi-level bundle snapshots.
 *
 * <p>All write routes under {@code /api/v1/product-bundles/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/product-bundles/snapshots")
public class FrozenBundleSnapshotController {

    private final FrozenBundleSnapshotService service;

    public FrozenBundleSnapshotController(FrozenBundleSnapshotService service) {
        this.service = service;
    }

    @PostMapping("/freeze")
    public ResponseEntity<ApiResponse<FrozenBundleSnapshotDto>> freezeSnapshot(
            @RequestParam(defaultValue = "COMPOSE") BundleWritePath writePath,
            @RequestBody FreezeBundleSnapshotRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.freezeSnapshot(writePath, request), "Frozen bundle snapshot created"));
    }

    @GetMapping("/{releaseVersion}/{rootProductId}")
    public ResponseEntity<ApiResponse<FrozenBundleSnapshotDto>> resolveFrozenRelease(
            @PathVariable String releaseVersion,
            @PathVariable Long rootProductId) {
        return ResponseEntity.ok(ApiResponse.success(service.resolveFrozenRelease(releaseVersion, rootProductId)));
    }
}
