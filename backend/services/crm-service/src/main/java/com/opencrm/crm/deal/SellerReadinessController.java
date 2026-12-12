package com.opencrm.crm.deal;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-503 (A5.1 / A5.2) read-only REST endpoint for actionable seller readiness,
 * strictly separate from opportunity forecast probability and weighted pipeline totals.
 */
@RestController
@RequestMapping(WinLossForecastController.BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Deal Analytics", description = "Actionable seller qualification readiness (separate from forecast probability)")
public class SellerReadinessController {

    private final SellerReadinessService readinessService;

    @GetMapping("/readiness")
    @Operation(summary = "Actionable seller readiness score",
            description = "Returns qualification readiness (0-100), contributing facts, evidence age, missing items, and next playbook question without altering forecast probability or weighted pipeline totals.")
    public ApiResponse<SellerReadinessResponse> getSellerReadiness(
            @RequestParam(required = false) Long dealId,
            @RequestParam(required = false) Long leadId,
            @RequestParam(required = false) String horizon) {
        return ApiResponse.success(readinessService.evaluateReadiness(dealId, leadId, horizon));
    }
}
