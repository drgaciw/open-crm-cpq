package com.opencrm.pricebook.internal;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/price-books")
@RequiredArgsConstructor
public class InternalPriceBookController {

    private final PriceBookInternalResolutionService resolutionService;
    private final ObjectProvider<PriceBookAsOfResolutionService> asOfResolutionService;

    @PostMapping("/resolve-batch")
    public ApiResponse<ResolveBatchResponse> resolveBatch(@Valid @RequestBody ResolveBatchRequest request) {
        ResolveBatchResponse data = resolutionService.resolveBatch(
                request.getRegion(),
                request.getProductExternalIds());
        return ApiResponse.success(data);
    }

    @PostMapping("/resolve-as-of")
    public ApiResponse<ResolveAsOfResponse> resolveAsOf(@Valid @RequestBody ResolveAsOfRequest request) {
        PriceBookAsOfResolutionService service = asOfResolutionService.getIfAvailable();
        if (service == null) {
            throw new BusinessException(
                    "As-of price book resolution is unavailable",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    PriceBookAsOfResolutionService.UNRESOLVED_BASIS);
        }
        return ApiResponse.success(service.resolveAsOf(request));
    }
}
