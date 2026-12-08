package com.opencrm.contract.documents.dryrun;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewRequest;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.DryRunPreviewResponse;
import com.opencrm.contract.documents.dryrun.LifecycleDryRunDtos.ReversibilityCheckResponse;
import com.opencrm.contract.security.CallerTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-551 strictly read-only dry-run preview and reversibility check REST API.
 *
 * <p>Tenant is derived exclusively from verified JWT {@code tid} via {@link CallerTenant#required()}.
 * RBAC is enforced by {@link LifecycleDryRunSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(LifecycleDryRunController.PATH)
@RequiredArgsConstructor
@Tag(name = "Lifecycle Dry-Run", description = "DRG-551 read-only dry-run preview and reversibility check")
public class LifecycleDryRunController {

    public static final String PATH = "/api/v1/contracts/lifecycle-dry-run";

    private final LifecycleDryRunService dryRunService;
    private final LifecycleReversibleCheckService reversibleCheckService;

    @PostMapping("/preview")
    @Operation(summary = "PreviewLifecycleDryRun",
            description = "Read-only dry-run preview (#667 D1-A) with zero writes across CAM, outbox, and audit tables.")
    public ApiResponse<DryRunPreviewResponse> preview(@Valid @RequestBody DryRunPreviewRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(dryRunService.preview(tenantId, request), "Dry-run preview evaluated");
    }

    @GetMapping("/reversibility/{documentId}")
    @Operation(summary = "CheckAmendmentReversibility",
            description = "Read-only reversibility classification (REMEDY_NEW_REVISION, REMEDY_CORRECTING_AMENDMENT, or TERMINAL_NOT_REVERSIBLE).")
    public ApiResponse<ReversibilityCheckResponse> checkReversibility(@PathVariable UUID documentId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(reversibleCheckService.checkReversibility(tenantId, documentId));
    }
}
