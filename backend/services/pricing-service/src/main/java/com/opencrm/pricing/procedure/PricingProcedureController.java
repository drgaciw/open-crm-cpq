package com.opencrm.pricing.procedure;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Pricing procedures. Like the sibling pricing admin controllers, access is governed by the security filter chain. */
@RestController
@RequestMapping("/api/v1/pricing/procedures")
@RequiredArgsConstructor
@Tag(name = "Pricing Procedures", description = "Ordered, versioned pricing stage pipelines")
public class PricingProcedureController {

    private final PricingProcedureService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "DefinePricingProcedure", description = "Records the next draft version for a procedure key")
    public ApiResponse<PricingProcedureDto> define(@Valid @RequestBody DefinePricingProcedureRequest request) {
        return ApiResponse.success(service.define(request), "Pricing procedure defined successfully");
    }

    @PostMapping("/{procedureKey}/versions/{versionNumber}/release")
    @Operation(summary = "Release a pricing procedure version", description = "Emits PricingProcedureReleased")
    public ApiResponse<PricingProcedureDto> release(@PathVariable String procedureKey,
                                                    @PathVariable int versionNumber) {
        return ApiResponse.success(service.release(procedureKey, versionNumber),
                "Pricing procedure released successfully");
    }

    @GetMapping("/{procedureKey}/versions/{versionNumber}")
    @Operation(summary = "Get a pricing procedure version")
    public ApiResponse<PricingProcedureDto> get(@PathVariable String procedureKey, @PathVariable int versionNumber) {
        return ApiResponse.success(service.get(procedureKey, versionNumber));
    }

    @GetMapping("/{procedureKey}/released")
    @Operation(summary = "Get the highest released version of a pricing procedure")
    public ApiResponse<PricingProcedureDto> getReleased(@PathVariable String procedureKey) {
        return ApiResponse.success(service.getReleased(procedureKey));
    }
}
