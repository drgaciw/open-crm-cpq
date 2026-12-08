package com.opencrm.contract.backfill;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.ApplyRequest;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.ApplyResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.CompensateResult;
import com.opencrm.contract.backfill.AmendmentHistoryBackfillDtos.DryRunResult;
import com.opencrm.contract.security.CallerTenant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-566 Admin-only REST API for legacy amendment history backfill ({@code V1_37_HISTORY_BACKFILL}).
 * Strictly scoped to the authenticated caller's JWT {@code tid} via {@link CallerTenant#required()}.
 */
@RestController
@RequestMapping(AmendmentHistoryBackfillController.BASE_PATH)
public class AmendmentHistoryBackfillController {

    public static final String BASE_PATH = "/api/v1/contracts/admin/history-backfill";

    private final AmendmentHistoryBackfillService service;

    public AmendmentHistoryBackfillController(AmendmentHistoryBackfillService service) {
        this.service = service;
    }

    @GetMapping("/dry-run")
    public ApiResponse<DryRunResult> dryRun() {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.dryRun(tenantId));
    }

    @PostMapping("/apply")
    public ApiResponse<ApplyResult> apply(@RequestBody(required = false) ApplyRequest request) {
        UUID tenantId = CallerTenant.required();
        boolean confirmed = request != null && Boolean.TRUE.equals(request.dryRunConfirmed());
        return ApiResponse.success(service.apply(tenantId, confirmed));
    }

    @PostMapping("/compensate")
    public ApiResponse<CompensateResult> compensate() {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.compensate(tenantId));
    }
}
