package com.opencrm.pricing.lines;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Access is governed by the security filter chain, as for the other pricing endpoints. */
@RestController
@RequestMapping("/api/v1/pricing/price-lines")
@RequiredArgsConstructor
@Tag(name = "Price Lines", description = "Server-side pricing of a configuration's lines")
public class PriceLinesController {

    private final PriceLinesService service;

    @PostMapping
    @Operation(summary = "PriceLines",
            description = "Prices the lines, records the pricing audit and BC-20 entry, and emits LinesPriced")
    public ApiResponse<PriceLinesResponse> priceLines(@Valid @RequestBody PriceLinesRequest request) {
        return ApiResponse.success(service.priceLines(request), "Lines priced successfully");
    }
}
