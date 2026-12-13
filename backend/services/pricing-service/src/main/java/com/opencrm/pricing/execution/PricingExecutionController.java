package com.opencrm.pricing.execution;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.pooling.PoolAccess;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST controller for Pricing Execution.
 */
@RestController
@RequestMapping("/api/v1/pricing")
@RequiredArgsConstructor
@Tag(name = "Pricing Execution", description = "Pricing execution and audit endpoints")
public class PricingExecutionController {

    private final PricingExecutionService pricingExecutionService;
    private final PriceOverridePolicy priceOverridePolicy;
    private final PricingAuditViews auditViews;

    private WaterfallExplainService waterfallExplainService;

    @org.springframework.beans.factory.annotation.Autowired
    public void setWaterfallExplainService(WaterfallExplainService waterfallExplainService) {
        this.waterfallExplainService = waterfallExplainService;
    }

    @GetMapping("/waterfall/{quoteExternalId}")
    @Operation(summary = "Explain recorded waterfall", description = "Returns the latest recorded quote waterfall, or a specific auditId; never recalculates pricing")
    public ApiResponse<com.opencrm.pricing.waterfall.PricingWaterfall> explainWaterfall(
            @PathVariable String quoteExternalId, @RequestParam(required = false) Long auditId) {
        return ApiResponse.success(waterfallExplainService.explain(quoteExternalId, auditId));
    }

    @GetMapping("/waterfall/{quoteExternalId}/lines/{lineIndex}")
    @Operation(summary = "Explain recorded waterfall for one line", description = "Returns only the recorded steps attributed to the zero-based line; 404 for an unknown line or an audit recorded before line attribution")
    public ApiResponse<com.opencrm.pricing.waterfall.PricingWaterfall> explainWaterfallLine(
            @PathVariable String quoteExternalId, @PathVariable int lineIndex, @RequestParam(required = false) Long auditId) {
        return ApiResponse.success(waterfallExplainService.explainLine(quoteExternalId, auditId, lineIndex));
    }

    /**
     * Execute pricing calculation.
     */
    @PostMapping("/execute")
    @Operation(summary = "Execute pricing", description = "Execute pricing calculation with full audit trail")
    public ApiResponse<PricingResult> execute(@Valid @RequestBody PricingContext context) {
        PoolAccess.rejectPublic(context);
        priceOverridePolicy.requireAllowed(context);
        PricingResult result = pricingExecutionService.execute(context);
        return ApiResponse.success(result, "Pricing executed successfully");
    }

    /**
     * Simulate pricing calculation without persisting audit log.
     */
    @PostMapping("/simulate")
    @Operation(summary = "Simulate pricing", description = "Simulate pricing calculation without persistence")
    public ApiResponse<PricingResult> simulate(@Valid @RequestBody PricingContext context) {
        PoolAccess.rejectPublic(context);
        PricingResult result = pricingExecutionService.simulate(context);
        return ApiResponse.success(result, "Pricing simulated successfully");
    }

    /**
     * Simulate pricing for multiple contexts in one request.
     */
    @PostMapping("/simulate/bulk")
    @ResponseStatus(HttpStatus.OK)
    @Operation(summary = "Bulk simulate pricing", description = "Simulate pricing for multiple contexts")
    public ApiResponse<BulkPricingSimulationResponse> simulateBulk(
            @Valid @RequestBody BulkPricingSimulationRequest request) {
        request.getContexts().forEach(PoolAccess::rejectPublic);
        BulkPricingSimulationResponse result = pricingExecutionService.simulateBulk(request.getContexts());
        return ApiResponse.success(result, "Bulk pricing simulation completed");
    }

    /**
     * Get audit trail for a quote.
     */
    @GetMapping("/audit/{quoteExternalId}")
    @Operation(summary = "Get audit trail", description = "Retrieve pricing audit trail for a quote")
    public ApiResponse<List<?>> getAuditTrail(@PathVariable String quoteExternalId) {
        List<PricingAuditLog> auditLogs = pricingExecutionService.getAuditTrail(quoteExternalId);
        return ApiResponse.success(auditViews.forCaller(auditLogs));
    }
}
