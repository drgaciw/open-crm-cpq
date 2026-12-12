package com.opencrm.quote.analytics;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteCycleStatsResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteErosionReportResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only quote analytics routes under the existing {@code /api/v1/quotes/**} gateway prefix:
 * DRG-501 ({@code /cycle-stats}) and DRG-502 ({@code /erosion-report}).
 */
@RestController
@RequestMapping("/api/v1/quotes/analytics")
@RequiredArgsConstructor
@Tag(name = "Quote Analytics", description = "Tenant-scoped quote cycle-time and discount/margin erosion analytics")
public class QuoteAnalyticsController {

    private final QuoteAnalyticsService analyticsService;

    @GetMapping("/cycle-stats")
    @Operation(summary = "DRG-501: Quote cycle-time and status/approval analytics grouped by segment, region, and status")
    public ApiResponse<QuoteCycleStatsResponse> getCycleStats(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String dealType,
            @RequestParam(required = false) String ownerId,
            @RequestParam(required = false) String productId) {
        return ApiResponse.success(analyticsService.getCycleStats(
                from, to, region, dealType, ownerId, productId));
    }

    @GetMapping("/erosion-report")
    @Operation(summary = "DRG-502: Discount & margin erosion report strictly grouped by currency with quarterly trend")
    public ApiResponse<QuoteErosionReportResponse> getErosionReport(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String dealType,
            @RequestParam(required = false) String currency) {
        return ApiResponse.success(analyticsService.getErosionReport(
                from, to, region, dealType, currency));
    }
}
