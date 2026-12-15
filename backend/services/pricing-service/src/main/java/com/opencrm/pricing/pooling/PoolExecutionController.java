package com.opencrm.pricing.pooling;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class PoolExecutionController {
    private final PricingExecutionService pricing;
    private final PoolingProperties properties;

    @PostMapping("/internal/v1/pricing/pooled-quotes")
    @Operation(summary = "Price a complete persisted quote snapshot (quote-service app only)")
    public ApiResponse<PricingResult> execute(@Valid @RequestBody PooledQuote quote) {
        if (!PoolAccess.tenant(properties).equals(quote.tenantId())) throw PooledQuote.miss();
        var lines = quote.lines().stream().map(l -> PricingLineRequest.builder()
                .productExternalId(l.productExternalId()).quantity(l.quantity()).lineItemType(l.lineItemType())
                .pool(new PoolLine(l.lineId(), quote.version(), null, l.bundleId(), l.groupId(),
                        l.billingUnit(), l.start(), l.endExclusive())).build()).toList();
        var context = PricingContext.builder().customerExternalId(quote.customerExternalId())
                .quoteExternalId(quote.quoteExternalId()).region(quote.region()).currency(quote.currency())
                .pricingDate(LocalDate.now(ZoneOffset.UTC)).termStartDate(quote.termStartDate())
                .durationInMonths(quote.durationInMonths()).subscriptionType(quote.subscriptionType())
                .metadata(quote.dealType() == null ? null : Map.of("dealType", quote.dealType())).lineItems(lines).build();
        return ApiResponse.success(pricing.execute(context));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    ResponseEntity<ApiResponse<Void>> unreadableBody() {
        var miss = PooledQuote.miss();
        return ResponseEntity.status(miss.getStatus()).body(
                ApiResponse.error(miss.getMessage(), miss.getErrorCode(), MDC.get("traceId")));
    }
}
