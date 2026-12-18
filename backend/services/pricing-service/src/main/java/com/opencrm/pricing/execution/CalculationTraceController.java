package com.opencrm.pricing.execution;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.execution.CalculationReplayService.ComparisonTermsOverride;
import com.opencrm.pricing.execution.CalculationReplayService.ModeReplayResult;
import com.opencrm.pricing.execution.CalculationReplayService.ReplayMode;
import com.opencrm.pricing.execution.WaterfallExplainService.DisambiguatedLineWaterfall;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * ReplayCalculation (DRG-311) and three-mode reproducible explanation replay (DRG-440 / DRG-1023 A10/T23).
 * {@code Admin} only, see {@link CalculationTraceSecurityConfiguration}.
 */
@RestController
@RequestMapping(CalculationTraceController.PATH)
@Tag(name = "Calculation Traces", description = "Replay and comparison of recorded pricing calculations")
public class CalculationTraceController {

    public static final String PATH = "/api/v1/pricing/traces";

    private final CalculationReplayService replayService;
    private WaterfallExplainService waterfallExplainService;

    public CalculationTraceController(CalculationReplayService replayService) {
        this.replayService = replayService;
    }

    @Autowired(required = false)
    public void setWaterfallExplainService(WaterfallExplainService waterfallExplainService) {
        this.waterfallExplainService = waterfallExplainService;
    }

    @PostMapping("/{auditId}/replay")
    @Operation(summary = "ReplayCalculation",
            description = "Re-runs the recorded calculation of a pricing audit from its trace and reports MATCH, or "
                    + "MISMATCH with the differing price elements. Writes no audit row.")
    public ApiResponse<CalculationReplayResult> replay(@PathVariable Long auditId) {
        return ApiResponse.success(replayService.replay(auditId));
    }

    @PostMapping("/{auditId}/replay/modes/{mode}")
    @Operation(summary = "ReplayCalculation (A10 three-mode replay)",
            description = "Executes STORED_EVIDENCE, PINNED_VERSION_REEVALUATION, or CURRENT_CATALOG_COMPARISON "
                    + "(with optional changed commercial terms on a separate non-mutating revision). Role visibility is "
                    + "derived solely from the trusted security context.")
    public ApiResponse<ModeReplayResult> replayWithMode(
            @PathVariable Long auditId,
            @PathVariable ReplayMode mode,
            @RequestBody(required = false) ComparisonTermsOverride termsOverride) {
        return ApiResponse.success(replayService.replay(auditId, mode, termsOverride));
    }

    @PostMapping("/{baseAuditId}/compare/{comparisonAuditId}")
    @Operation(summary = "Compare two recorded pricing revisions",
            description = "Compares two persisted audit revisions without executing pricing or mutating either row, "
                    + "with identical-SKU disambiguation and role-filtered trees.")
    public ApiResponse<ModeReplayResult> compareRevisions(
            @PathVariable Long baseAuditId,
            @PathVariable Long comparisonAuditId) {
        return ApiResponse.success(replayService.compareAuditRevisions(baseAuditId, comparisonAuditId));
    }

    @GetMapping("/{auditId}/lines")
    @Operation(summary = "Explain recorded lines with identical-SKU disambiguation",
            description = "Returns recorded line waterfalls keyed unambiguously by index, SKU, and line discriminator "
                    + "with zero cost exposure for non-Admin callers.")
    public ApiResponse<List<DisambiguatedLineWaterfall>> explainLinesDisambiguated(
            @PathVariable Long auditId,
            @RequestParam String quoteExternalId) {
        if (waterfallExplainService == null) {
            throw new BusinessException("Waterfall explain is unavailable",
                    HttpStatus.SERVICE_UNAVAILABLE, "WATERFALL_EXPLAIN_UNAVAILABLE");
        }
        return ApiResponse.success(waterfallExplainService.explainLinesDisambiguated(quoteExternalId, auditId));
    }
}
