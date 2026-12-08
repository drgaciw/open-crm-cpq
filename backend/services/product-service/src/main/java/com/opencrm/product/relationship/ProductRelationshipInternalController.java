package com.opencrm.product.relationship;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.AllowedTransitionResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * DRG-576 + DRG-599 internal read-only evaluation API ({@code /internal/**}, gated to
 * {@code Internal.Invoke} by {@code OpenCrmSecurityAutoConfiguration}).
 *
 * <p>Never mutates state and never returns any price, amount, or currency field.
 */
@RestController
@RequestMapping("/internal/v1/product-relationships")
@RequiredArgsConstructor
@Tag(name = "Internal product relationships", description = "Service-to-service read-only relationship & hold evaluation")
public class ProductRelationshipInternalController {

    private final ProductRelationshipService relationshipService;

    @PostMapping("/allowed-transitions")
    @Operation(summary = "Evaluate whether a SKU transition is allowed on effectiveDate (read-only, no prices)")
    public ApiResponse<AllowedTransitionResponse> evaluateAllowedTransitions(
            @RequestBody AllowedTransitionRequest request) {
        return ApiResponse.success(relationshipService.evaluateAllowedTransition(request));
    }

    @GetMapping("/allowed-transitions")
    @Operation(summary = "Evaluate whether a SKU transition is allowed on effectiveDate via query params (read-only)")
    public ApiResponse<AllowedTransitionResponse> evaluateAllowedTransitionsGet(
            @RequestParam String sourceSku,
            @RequestParam String targetSku,
            @RequestParam ProductRelationshipType relationshipType,
            @RequestParam(required = false) LifecycleAction lifecycleAction,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate effectiveDate,
            @RequestParam(required = false) Integer pinnedVersion,
            @RequestParam(required = false) String tenantId) {
        AllowedTransitionRequest request = new AllowedTransitionRequest(
                sourceSku, targetSku, relationshipType, lifecycleAction, effectiveDate, pinnedVersion, tenantId);
        return ApiResponse.success(relationshipService.evaluateAllowedTransition(request));
    }
}
