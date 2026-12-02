package com.opencrm.pricing.contracted;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDate;
import java.util.regex.Pattern;

/**
 * Account contracted prices (DRG-436 / BC-03-06). Recording needs the {@code Admin} role
 * ({@link ContractedPriceSecurityConfiguration}); the lookup only needs an authenticated caller.
 */
@RestController
@RequestMapping(ContractedPriceController.PATH)
@RequiredArgsConstructor
@Tag(name = "Contracted Prices", description = "Negotiated unit prices per account and SKU over a validity window")
public class ContractedPriceController {

    static final String PATH = "/api/v1/pricing/contracted-prices";
    static final String QUERY_INVALID = "CONTRACTED_PRICE_QUERY_INVALID";

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private final ContractedPriceService service;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "RecordContractedPrice",
            description = "Admin only. Emits ContractedPriceRecorded. 409 CONTRACTED_PRICE_OVERLAP when the window "
                    + "overlaps one already recorded.")
    public ApiResponse<ContractedPriceDto> record(@Valid @RequestBody RecordContractedPriceRequest request) {
        return ApiResponse.success(service.record(request), "Contracted price recorded successfully");
    }

    /**
     * Parameters are declared optional and checked here: a missing one would otherwise reach the module handler's
     * generic 500.
     */
    @GetMapping("/resolve")
    @Operation(summary = "GetContractedPrice",
            description = "The account's contracted unit price of a SKU in a currency on a date. 404 when none.")
    public ApiResponse<ContractedPriceDto> resolve(
            @RequestParam(required = false) String customerExternalId,
            @RequestParam(required = false) String productExternalId,
            @Parameter(description = "Three upper-case letters")
            @RequestParam(required = false) String currency,
            @Parameter(description = "ISO date; defaults to today")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        requireText(customerExternalId, "customerExternalId");
        requireText(productExternalId, "productExternalId");
        if (currency == null || !CURRENCY.matcher(currency).matches()) {
            throw invalidQuery("currency must be three upper-case letters");
        }
        return ApiResponse.success(service.get(customerExternalId, productExternalId, currency, asOf));
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw invalidQuery(name + " is required");
        }
    }

    private static BusinessException invalidQuery(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, QUERY_INVALID);
    }

    /** An {@code asOf} that is not ISO {@code YYYY-MM-DD}: 400, rather than the module handler's generic 500. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> badParameter(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Parameter " + e.getName() + " must be an ISO date (YYYY-MM-DD)", QUERY_INVALID,
                MDC.get("traceId")));
    }

    /** Malformed JSON, including a date that is not {@code yyyy-MM-dd}: 400, for the same reason. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> unreadableBody(HttpMessageNotReadableException e) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed contracted price request", "MALFORMED_REQUEST", MDC.get("traceId")));
    }
}
