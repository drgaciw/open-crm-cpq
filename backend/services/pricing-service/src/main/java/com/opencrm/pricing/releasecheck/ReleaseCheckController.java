package com.opencrm.pricing.releasecheck;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.releasecheck.ReleaseReport.Draft;
import com.opencrm.pricing.releasecheck.ReleaseReport.Fixture;
import com.opencrm.pricing.releasecheck.ReleaseReport.Review;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@ConditionalOnProperty(prefix = "opencrm.pricing.release-check", name = "enabled", havingValue = "true")
@RequestMapping(ReleaseCheckController.PATH)
@RequiredArgsConstructor
class ReleaseCheckController {
    static final String PATH = "/api/v1/pricing/release-checks";
    private final ReleaseCheckService service;

    @PostMapping
    @Operation(summary = "Compare two pinned book snapshots in an isolated pricing sandbox",
            description = "Creates a new offline revision, superseding prior decisions for this book. Never publishes.")
    ApiResponse<ReleaseReport> run(Authentication caller, @RequestBody ReleasePlan plan) {
        return ApiResponse.success(service.run(caller, plan));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read role-filtered evidence and current hold for a recorded run")
    ApiResponse<ReleaseReport> read(Authentication caller, @PathVariable UUID id) {
        return ApiResponse.success(service.read(caller, id));
    }

    @PostMapping("/{id}/replay")
    @Operation(summary = "Recalculate from recorded artifacts and verify the original digest")
    ApiResponse<ReleaseReport> replay(Authentication caller, @PathVariable UUID id) {
        return ApiResponse.success(service.replay(caller, id));
    }

    @PostMapping("/{id}/review")
    @Operation(summary = "Record an independent review of intentional changes, not a policy exception")
    ApiResponse<ReleaseReport> review(Authentication caller, @PathVariable UUID id, @RequestBody Review review) {
        return ApiResponse.success(service.review(caller, id, review));
    }

    @PostMapping("/{id}/draft")
    @Operation(summary = "Select a permitted recorded alternative as a draft only; missing or stale advice yields no draft")
    ApiResponse<Draft> draft(Authentication caller, @PathVariable UUID id, @RequestBody(required = false) Fixture fixture) {
        return ApiResponse.success(service.draft(caller, id, fixture).orElse(null));
    }
}
