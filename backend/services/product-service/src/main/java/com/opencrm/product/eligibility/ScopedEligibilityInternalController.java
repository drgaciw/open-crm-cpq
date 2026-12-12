package com.opencrm.product.eligibility;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DRG-422 (A1.1..A1.2) service-to-service internal eligibility evaluation endpoints.
 * Gated exclusively by {@code Internal.Invoke} via {@code OpenCrmSecurityAutoConfiguration} ({@code /internal/**}).
 */
@RestController
@RequestMapping("/internal/v1/products/eligibility")
public class ScopedEligibilityInternalController {

    private final ScopedEligibilityService service;

    public ScopedEligibilityInternalController(ScopedEligibilityService service) {
        this.service = service;
    }

    @PostMapping("/evaluate")
    public ResponseEntity<ApiResponse<EvaluateEligibilityResponse>> evaluate(
            @RequestBody EvaluateEligibilityRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.evaluate(request)));
    }

    @PostMapping("/re-evaluate")
    public ResponseEntity<ApiResponse<ReEvaluateEligibilityResponse>> reEvaluate(
            @RequestBody ReEvaluateEligibilityRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.reEvaluate(request)));
    }
}
