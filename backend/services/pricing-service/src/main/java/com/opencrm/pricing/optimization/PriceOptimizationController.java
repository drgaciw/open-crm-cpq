package com.opencrm.pricing.optimization;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.AdvisoryComparisonResult;
import com.opencrm.pricing.optimization.PriceAdvisoryComparisonService.SeparateRevisionComparison;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Advisory price optimization &amp; server-authoritative alternative comparison (DRG-440 / DRG-1023).
 * {@code Admin} only ({@link PriceOptimizationSecurityConfiguration}).
 */
@RestController
@RequestMapping(PriceOptimizationController.PATH)
@Tag(name = "Price Optimization", description = "Advisory price recommendations and comparisons; never authoritative")
public class PriceOptimizationController {

    static final String PATH = "/api/v1/pricing/optimize";

    private final PriceOptimizationService service;
    private PriceAdvisoryComparisonService comparisonService;

    public PriceOptimizationController(PriceOptimizationService service) {
        this.service = service;
    }

    @Autowired(required = false)
    public void setComparisonService(PriceAdvisoryComparisonService comparisonService) {
        this.comparisonService = comparisonService;
    }

    @PostMapping
    @Operation(summary = "Recommend prices (advisory)",
            description = "Admin only. Recommends a unit price inside the guidance band beside the current price. "
                    + "Applies nothing; records the advice and model version in the BC-20 audit trail.")
    public ApiResponse<PriceOptimizationResponse> optimize(@Valid @RequestBody PriceOptimizationRequest request) {
        return ApiResponse.success(service.optimize(request), "Advisory recommendation");
    }

    @PostMapping("/compare")
    @Operation(summary = "Compare eligible alternatives with observe-only margin & hard-limit facts (advisory)",
            description = "Admin only. Computes deterministic pricing and observe-only BC-04 margin/hard-limit facts "
                    + "from server state and ranks only independently validated canonical catalog offers (ADR-015).")
    public ApiResponse<AdvisoryComparisonResult> compare(@Valid @RequestBody AdvisoryComparisonRequest request) {
        if (comparisonService == null) {
            throw new BusinessException("Advisory comparison is unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE, "ADVISORY_COMPARISON_UNAVAILABLE");
        }
        return ApiResponse.success(comparisonService.compare(request), "Advisory comparison");
    }

    @PostMapping("/compare/revision")
    @Operation(summary = "Compare eligible alternatives on a separate non-mutating revision (advisory)",
            description = "Admin only. Allocates a separate comparison revision without mutating base quote pricing, "
                    + "approvals, or price guarantee.")
    public ApiResponse<SeparateRevisionComparison> compareOnSeparateRevision(
            @Valid @RequestBody AdvisoryComparisonRequest request) {
        if (comparisonService == null) {
            throw new BusinessException("Advisory comparison is unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE, "ADVISORY_COMPARISON_UNAVAILABLE");
        }
        return ApiResponse.success(comparisonService.compareOnSeparateRevision(request),
                "Separate revision advisory comparison");
    }

    /** Malformed JSON, a bad date or an unknown/forged field: 400, rather than the module handler's generic 500. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed price optimization request", "MALFORMED_REQUEST", MDC.get("traceId")));
    }
}
