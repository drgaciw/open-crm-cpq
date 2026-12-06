package com.opencrm.pricing.continuation;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-974: the continuation evaluation quote-service's {@code PricingServiceClient.evaluateContinuation} calls.
 * Read-only: it persists nothing (the commercial decision trail is DRG-612). Access is by role alone, the execution
 * role group in {@code PricingRoleSecurityConfiguration}.
 */
@RestController
@RequestMapping("/api/v1/pricing/continuation")
@RequiredArgsConstructor
@Tag(name = "Pricing Continuation", description = "Add, update and remove line evaluation with decision identity")
public class ContinuationEvaluateController {

    private final ContinuationEvaluationService service;

    @PostMapping("/evaluate")
    @Operation(summary = "Evaluate a continuation",
            description = "Returns one policy decision id per line. Lines whose procedure is not bound are UNBOUND with no amount")
    public ApiResponse<ContinuationEvaluateResponse> evaluate(@Valid @RequestBody ContinuationEvaluateRequest request) {
        ContinuationEvaluateResponse data = service.evaluate(request);
        // The success factories do not set traceId; the caller compares the envelope id with the body id.
        return ApiResponse.<ContinuationEvaluateResponse>builder()
                .success(true)
                .traceId(data.traceId())
                .data(data)
                .message("Continuation evaluated")
                .build();
    }
}
