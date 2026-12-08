package com.opencrm.contract.restructure;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanRequest;
import com.opencrm.contract.restructure.RestructurePlanDtos.RestructurePlanResponse;
import com.opencrm.contract.security.CallerTenant;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-559 read-only on-prem to SaaS restructure 3-unit planner REST API.
 *
 * <p>Tenant is derived strictly from verified JWT {@code tid} via {@link CallerTenant#required()}.
 * RBAC is enforced by {@link RestructureSecurityConfiguration}.</p>
 */
@RestController
@RequestMapping(RestructurePlanController.PATH)
@RequiredArgsConstructor
@Tag(name = "Contract Restructure Planner", description = "DRG-559 on-prem to SaaS restructure 3-unit planner")
public class RestructurePlanController {

    public static final String PATH = "/api/v1/contracts/restructure";

    private final RestructurePlanService service;

    @PostMapping("/plan")
    @Operation(summary = "PlanContractRestructure",
            description = "Validates a DRG-559 RESTRUCTURE request and returns a deterministic 3-unit create-before-terminate plan with s4ExecutionHeld=true.")
    public ApiResponse<RestructurePlanResponse> plan(@Valid @RequestBody RestructurePlanRequest request) {
        UUID tenantId = CallerTenant.required();
        return ApiResponse.success(service.plan(tenantId, request), "Restructure plan evaluated");
    }
}
