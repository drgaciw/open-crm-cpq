package com.opencrm.pricing.currency;

import com.opencrm.common.dto.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** ADR-016 service identity plus a server-owned policy decision for this conversion. */
@RestController
@RequiredArgsConstructor
public class CurrencyConversionController {

    private final CurrencyConversionService service;

    @PostMapping("/internal/v1/pricing/currency-rates/convert")
    @PreAuthorize("hasAuthority('ROLE_INTERNAL_INVOKE')")
    public ApiResponse<CurrencyConversionService.Result> convert(
            @Valid @RequestBody CurrencyConversionService.Request request) {
        return ApiResponse.success(service.convert(request));
    }
}
