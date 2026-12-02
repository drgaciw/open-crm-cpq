package com.opencrm.pricing.currency;

import com.opencrm.common.dto.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/pricing/currency-rates")
@RequiredArgsConstructor
@Tag(name = "Currency Rates", description = "Effective-dated currency rates")
public class CurrencyRateController {

    private final CurrencyRateService service;
    private final Clock clock;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Record a currency rate")
    public ApiResponse<CurrencyRateDto> record(@Valid @RequestBody CurrencyRateRequest request) {
        return ApiResponse.success(service.recordRate(request), "Currency rate recorded successfully");
    }

    @GetMapping
    @Operation(summary = "Resolve the rate effective on a date (defaults to today)")
    public ApiResponse<CurrencyRateDto> get(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.success(service.getRate(from, to, asOf != null ? asOf : LocalDate.now(clock)));
    }
}
