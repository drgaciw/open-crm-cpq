package com.opencrm.contract.coterm;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationRequest;
import com.opencrm.contract.coterm.CoTermDtos.CoTermEvaluationResponse;
import com.opencrm.contract.security.CallerTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.stream.Collectors;

/**
 * DRG-554 read-only REST endpoint for evaluating co-termination alignment without merging agreements.
 */
@RestController
@RequestMapping(CoTermController.BASE_PATH)
@Tag(name = "Co-Termination Policy", description = "DRG-554 co-termination evaluation (no agreement merge)")
public class CoTermController {

    public static final String BASE_PATH = "/api/v1/contracts/coterm";

    private final CoTermPolicyService service;

    public CoTermController(CoTermPolicyService service) {
        this.service = service;
    }

    @PostMapping("/evaluate")
    @Operation(summary = "Evaluate co-termination target end date and per-line alignment (agreement merge not selected)")
    public ApiResponse<CoTermEvaluationResponse> evaluate(@Valid @RequestBody CoTermEvaluationRequest request) {
        return ApiResponse.success(service.evaluate(CallerTenant.required(), request));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String fields = ex.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + fields,
                CoTermPolicyService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed co-termination request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
