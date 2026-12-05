package com.opencrm.pricing.execution;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.execution.trace.CalculationReplayResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** ReplayCalculation (DRG-311). {@code Admin} only, see {@link CalculationTraceSecurityConfiguration}. */
@RestController
@RequestMapping(CalculationTraceController.PATH)
@RequiredArgsConstructor
@Tag(name = "Calculation Traces", description = "Replay of recorded pricing calculations")
public class CalculationTraceController {

    public static final String PATH = "/api/v1/pricing/traces";

    private final CalculationReplayService replayService;

    @PostMapping("/{auditId}/replay")
    @Operation(summary = "ReplayCalculation",
            description = "Re-runs the recorded calculation of a pricing audit from its trace and reports MATCH, or "
                    + "MISMATCH with the differing price elements. Writes no audit row.")
    public ApiResponse<CalculationReplayResult> replay(@PathVariable Long auditId) {
        return ApiResponse.success(replayService.replay(auditId));
    }
}
