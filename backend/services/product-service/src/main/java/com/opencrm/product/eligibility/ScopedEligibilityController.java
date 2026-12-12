package com.opencrm.product.eligibility;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.CreateRuleRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.EvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityRequest;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.ReEvaluateEligibilityResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.RuleResponse;
import com.opencrm.product.eligibility.ScopedEligibilityDtos.UpdateRuleRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DRG-422 (A1.1..A1.2) public catalog scoped eligibility REST API.
 *
 * <ul>
 *   <li>{@code POST /api/v1/products/eligibility/evaluate} and {@code /re-evaluate}: read-only fail-closed
 *       evaluation endpoints available to authenticated callers for their verified tenant.</li>
 *   <li>{@code GET /api/v1/products/eligibility/rules}: read-only tenant-scoped rule listing.</li>
 *   <li>{@code POST/PUT/DELETE /api/v1/products/eligibility/rules/**}: strictly {@code Admin}-only.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/products/eligibility")
public class ScopedEligibilityController {

    private final ScopedEligibilityService service;

    public ScopedEligibilityController(ScopedEligibilityService service) {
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

    @GetMapping("/rules")
    public ResponseEntity<ApiResponse<List<RuleResponse>>> listRules() {
        return ResponseEntity.ok(ApiResponse.success(service.listRules()));
    }

    @PostMapping("/rules")
    public ResponseEntity<ApiResponse<RuleResponse>> createRule(@RequestBody CreateRuleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(service.createRule(request), "Scoped eligibility rule created"));
    }

    @PutMapping("/rules/{id}")
    public ResponseEntity<ApiResponse<RuleResponse>> updateRule(
            @PathVariable Long id,
            @RequestBody UpdateRuleRequest request) {
        return ResponseEntity.ok(ApiResponse.success(service.updateRule(id, request)));
    }

    @DeleteMapping("/rules/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteRule(@PathVariable Long id) {
        service.deleteRule(id);
        return ResponseEntity.ok(ApiResponse.success(null, "Scoped eligibility rule deleted"));
    }
}
