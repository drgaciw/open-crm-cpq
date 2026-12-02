package com.opencrm.pricing.guidance;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.customer.CustomerSegment;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * REST controller for DRG-438 guidance bands. Like {@code CustomerController} it carries no
 * {@code @PreAuthorize}; access is governed by the gateway/security filter chain.
 */
@RestController
@RequestMapping("/api/v1/pricing/guidance-bands")
@RequiredArgsConstructor
@Tag(name = "Guidance Bands", description = "Margin guidance bands (floor, target, ceiling)")
public class GuidanceBandController {

    private final GuidanceBandService guidanceBandService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record a guidance band",
            description = "Records a band; overlapping volume range + effective window in the same segment/product scope is rejected")
    public ApiResponse<GuidanceBandDto> record(@Valid @RequestBody GuidanceBandRecordRequest request) {
        return ApiResponse.success(guidanceBandService.recordBand(request), "Guidance band recorded successfully");
    }

    @GetMapping("/resolve")
    @Operation(summary = "GetGuidanceBand",
            description = "Resolves the band for segment, product and volume as of a date (default today). "
                    + "Product-specific bands beat segment-wide bands. 404 with a reason when none applies.")
    public ApiResponse<GuidanceBandResolution> resolve(
            @RequestParam CustomerSegment segment,
            @RequestParam(required = false) String productExternalId,
            @RequestParam BigDecimal volume,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        GuidanceBandResolution resolution =
                guidanceBandService.getGuidanceBand(segment, productExternalId, volume, asOf);
        if (!resolution.found()) {
            throw new ResourceNotFoundException(resolution.reason());
        }
        return ApiResponse.success(resolution);
    }
}
