package com.opencrm.product.relationship;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateEligibilityRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.CreateRelationshipRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.DisputeAuditResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.OpenDisputeRequest;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductEligibilityResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ProductRelationshipResponse;
import com.opencrm.product.relationship.ProductRelationshipDtos.ResolveDisputeRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * DRG-576 + DRG-599 public REST API for catalog product relationships, lifecycle eligibility,
 * and sales dispute workflows.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Product relationships", description = "DRG-576 + DRG-599 catalog relationships, eligibility, and disputes")
public class ProductRelationshipController {

    private final ProductRelationshipService relationshipService;

    @PostMapping("/product-relationships")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a new immutable DRAFT product relationship version (Admin-only)")
    public ApiResponse<ProductRelationshipResponse> createRelationship(
            @Valid @RequestBody CreateRelationshipRequest request) {
        return ApiResponse.success(relationshipService.createRelationship(request), "Product relationship created");
    }

    @PostMapping("/product-relationships/{id}/activate")
    @Operation(summary = "Activate a DRAFT product relationship version (Admin-only)")
    public ApiResponse<ProductRelationshipResponse> activateRelationship(@PathVariable Long id) {
        return ApiResponse.success(relationshipService.activateRelationship(id), "Product relationship activated");
    }

    @PostMapping("/product-relationships/{id}/retire")
    @Operation(summary = "Retire a DRAFT or ACTIVE product relationship version (Admin-only)")
    public ApiResponse<ProductRelationshipResponse> retireRelationship(@PathVariable Long id) {
        return ApiResponse.success(relationshipService.retireRelationship(id), "Product relationship retired");
    }

    @PostMapping("/product-relationships/{id}/disputes")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Open a sales dispute on an ACTIVE relationship (commercial roles)")
    public ApiResponse<ProductRelationshipResponse> openDispute(
            @PathVariable Long id,
            @Valid @RequestBody OpenDisputeRequest request) {
        return ApiResponse.success(relationshipService.openDispute(id, request), "Product relationship disputed");
    }

    @PostMapping("/product-relationships/{id}/resolve")
    @Operation(summary = "Resolve a CONTESTED relationship dispute (Admin-only)")
    public ApiResponse<ProductRelationshipResponse> resolveDispute(
            @PathVariable Long id,
            @Valid @RequestBody ResolveDisputeRequest request) {
        return ApiResponse.success(relationshipService.resolveDispute(id, request), "Product relationship dispute resolved");
    }

    @GetMapping("/product-relationships")
    @Operation(summary = "List tenant-scoped product relationships")
    public ApiResponse<List<ProductRelationshipResponse>> listRelationships(
            @RequestParam(required = false) String sourceSku,
            @RequestParam(required = false) ProductRelationshipType relationshipType) {
        return ApiResponse.success(relationshipService.listRelationships(sourceSku, relationshipType));
    }

    @GetMapping("/product-relationships/{id}/dispute-audit")
    @Operation(summary = "Read append-only dispute audit trail for a tenant-owned product relationship")
    public ApiResponse<List<DisputeAuditResponse>> getDisputeAudit(@PathVariable Long id) {
        return ApiResponse.success(relationshipService.getDisputeAudit(id));
    }

    @PostMapping("/product-eligibility")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register an effective-dated lifecycle eligibility rule (Admin-only)")
    public ApiResponse<ProductEligibilityResponse> createEligibility(
            @Valid @RequestBody CreateEligibilityRequest request) {
        return ApiResponse.success(relationshipService.createEligibility(request), "Product eligibility created");
    }

    @GetMapping("/product-eligibility")
    @Operation(summary = "List tenant-scoped product lifecycle eligibility rules")
    public ApiResponse<List<ProductEligibilityResponse>> listEligibility(
            @RequestParam(required = false) String sku,
            @RequestParam(required = false) LifecycleAction lifecycleAction) {
        return ApiResponse.success(relationshipService.listEligibility(sku, lifecycleAction));
    }
}
