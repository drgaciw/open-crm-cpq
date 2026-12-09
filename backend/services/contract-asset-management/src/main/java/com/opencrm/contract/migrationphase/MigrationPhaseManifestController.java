package com.opencrm.contract.migrationphase;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.CoexistenceCheckResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseExpansionValidationRequest;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseExpansionValidationResponse;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseManifestPreviewRequest;
import com.opencrm.contract.migrationphase.MigrationPhaseDtos.PhaseManifestPreviewResponse;
import com.opencrm.contract.security.CallerTenant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-598 Admin-only read-only REST API for in-flight contract migration phase manifests.
 * Strictly scoped to the authenticated caller's JWT {@code tid} via {@link CallerTenant#required()}.
 */
@RestController
@RequestMapping(MigrationPhaseManifestController.BASE_PATH)
public class MigrationPhaseManifestController {

    public static final String BASE_PATH = "/api/v1/contracts/admin/migration-phases";

    private final MigrationPhaseManifestService service;

    public MigrationPhaseManifestController(MigrationPhaseManifestService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    public ApiResponse<PhaseManifestPreviewResponse> preview(@RequestBody PhaseManifestPreviewRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.previewPhaseManifest(tenantId, request));
    }

    @PostMapping("/validate-expansion")
    public ApiResponse<PhaseExpansionValidationResponse> validateExpansion(
            @RequestBody PhaseExpansionValidationRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.validateExpansion(tenantId, request));
    }

    @GetMapping("/coexistence/{subscriptionId}")
    public ApiResponse<CoexistenceCheckResponse> checkCoexistence(@PathVariable Long subscriptionId) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.checkCoexistence(tenantId, subscriptionId));
    }
}
