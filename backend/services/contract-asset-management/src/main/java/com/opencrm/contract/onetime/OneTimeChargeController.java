package com.opencrm.contract.onetime;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.onetime.OneTimeChargeDtos.BillingChargeFieldContractDto;
import com.opencrm.contract.onetime.OneTimeChargeDtos.ValidateOneTimeChargeRequest;
import com.opencrm.contract.security.CallerTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-572 read-only REST endpoint validating one-time &amp; retroactive charge lines and returning
 * the versioned {@link BillingChargeFieldContractDto} ({@code outboundDispatchEnabled=false}).
 */
@RestController
@RequestMapping(OneTimeChargeController.BASE_PATH)
@Tag(name = "One-Time Charges", description = "DRG-572 one-time & retroactive charge line validation and billing field contract")
public class OneTimeChargeController {

    public static final String BASE_PATH = "/api/v1/contracts/one-time-charges";

    private final OneTimeChargeService service;

    public OneTimeChargeController(OneTimeChargeService service) {
        this.service = service;
    }

    @PostMapping("/validate")
    @Operation(summary = "Validate a charge line and project its read-only v1.0 billing field contract")
    public ApiResponse<BillingChargeFieldContractDto> validate(@RequestBody ValidateOneTimeChargeRequest request) {
        return ApiResponse.success(service.validateAndProject(CallerTenant.required(), request));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed one-time charge validation request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
