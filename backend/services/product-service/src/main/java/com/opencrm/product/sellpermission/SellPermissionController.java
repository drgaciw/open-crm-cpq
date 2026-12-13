package com.opencrm.product.sellpermission;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.sellpermission.SellPermissionDtos.AdminSellPermissionPreviewDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetireProductCommand;
import com.opencrm.product.sellpermission.SellPermissionDtos.RetirementRecordDto;
import com.opencrm.product.sellpermission.SellPermissionDtos.UpsertSellPermissionRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-418 (A1.1..A1.3) REST endpoints for dated commercial sell permissions and dedicated retirement audit records.
 *
 * <p>All write routes under {@code /api/v1/products/**} are enforced Admin-only by {@code CatalogWriteRoleRules}.
 */
@RestController
@RequestMapping("/api/v1/products")
public class SellPermissionController {

    private final SellPermissionService service;

    public SellPermissionController(SellPermissionService service) {
        this.service = service;
    }

    @PutMapping("/{id}/sell-permissions")
    public ResponseEntity<ApiResponse<AdminSellPermissionPreviewDto>> upsertPermission(
            @PathVariable Long id,
            @RequestBody UpsertSellPermissionRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.upsertPermission(id, request)));
    }

    @GetMapping("/{id}/sell-permissions")
    public ResponseEntity<ApiResponse<AdminSellPermissionPreviewDto>> adminPreview(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(service.adminPreview(id)));
    }

    @PostMapping("/{id}/retire-with-record")
    public ResponseEntity<ApiResponse<RetirementRecordDto>> retireWithRecord(
            @PathVariable Long id,
            @RequestBody RetireProductCommand command) {
        return ResponseEntity.ok(ApiResponse.success(service.retireProduct(id, command), "Product retired"));
    }

    @GetMapping("/{id}/retirement-record")
    public ResponseEntity<ApiResponse<RetirementRecordDto>> getRetirementRecord(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(service.getRetirementRecord(id)));
    }
}
