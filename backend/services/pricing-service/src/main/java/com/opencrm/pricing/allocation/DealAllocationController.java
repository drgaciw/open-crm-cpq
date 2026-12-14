package com.opencrm.pricing.allocation;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.allocation.DealAllocation.Acceptance;
import com.opencrm.pricing.allocation.DealAllocation.Request;
import com.opencrm.pricing.allocation.DealAllocation.Reversal;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(DealAllocationController.PATH)
@RequiredArgsConstructor
class DealAllocationController {
    static final String PATH = "/api/v1/pricing/deal-allocations";
    private final DealAllocationService service;

    @PostMapping("/preview")
    @Operation(summary = "Propose a fixed concession or whole-quote target net against a versioned quote",
            description = "Read only. BLOCKED returns shortfall with zero assigned discounts. Routes are not approvals.")
    public ApiResponse<DealAllocation> preview(@Valid @RequestBody Request request) {
        return ApiResponse.success(service.preview(request));
    }

    @PostMapping("/accept")
    @Operation(summary = "Reprice and record an unchanged, approval-clear commercial allocation",
            description = "Supply the original request and preview digest. Stale, duplicate and blocked proposals return 409.")
    public ApiResponse<DealAllocation> accept(@Valid @RequestBody Acceptance acceptance) {
        return ApiResponse.success(service.accept(acceptance));
    }

    @PostMapping("/{digest}/reverse")
    @Operation(summary = "Reverse recorded line and period discounts exactly once without repricing")
    public ApiResponse<Reversal> reverse(@PathVariable String digest) {
        return ApiResponse.success(service.reverse(digest));
    }
}
