package com.opencrm.pricing.lines;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.pricing.pooling.PoolAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
        if (request.lines().stream().anyMatch(line -> line.pool() != null)) throw PoolAccess.forbidden();
        return ApiResponse.success(service.priceLines(request), "Lines priced successfully");
    }

    /** An unreadable body is the caller's error: 400, rather than the module handler's generic 500. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed price lines request", "MALFORMED_REQUEST", MDC.get("traceId")));
    }
}
