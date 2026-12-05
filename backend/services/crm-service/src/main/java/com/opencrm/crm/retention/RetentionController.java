package com.opencrm.crm.retention;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.crm.fact.FactTenantResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Retention windows and legal holds (DRG-313 / BC-20-05) under {@code /api/v1/retention/**}, ADR-016 {@code Admin}
 * only ({@link RetentionSecurityConfiguration}). Tenant is the verified JWT {@code tid}, as for the fact ledger; an
 * optional {@code tenant} query value must match it. Another tenant's hold answers 404. No route here deletes or
 * purges anything. The gateway predicate for this prefix is a follow-up.
 */
@RestController
@Validated
@RequestMapping(RetentionController.PATH)
@RequiredArgsConstructor
@Tag(name = "Retention and legal hold", description = "Retention windows per record type and legal holds")
public class RetentionController {

    static final String PATH = "/api/v1/retention";

    private final RetentionPolicyService policyService;
    private final LegalHoldService legalHoldService;

    @GetMapping("/policies")
    @Operation(summary = "List the effective retention window of every record type")
    public ApiResponse<List<RetentionPolicyResponse>> policies(@RequestParam(required = false) String tenant) {
        return ApiResponse.success(policyService.list(FactTenantResolver.requireTenant(tenant)));
    }

    @PutMapping("/policies/{recordType}")
    @Operation(summary = "Set the retention window for one record type",
            description = "Days an archived record is kept before a purge may remove it (1 to 3650)")
    public ApiResponse<RetentionPolicyResponse> setPolicy(
            @PathVariable String recordType,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody RetentionPolicyRequest request) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        return ApiResponse.success(policyService.set(authenticated, recordType, request), "Retention window set");
    }

    @GetMapping("/legal-holds")
    @Operation(summary = "List legal holds", description = "Active holds only unless active=false")
    public ApiResponse<List<LegalHoldResponse>> holds(
            @RequestParam(required = false) String tenant,
            @RequestParam(defaultValue = "true") boolean active) {
        return ApiResponse.success(legalHoldService.list(FactTenantResolver.requireTenant(tenant), active));
    }

    @PostMapping("/legal-holds")
    @Operation(summary = "PlaceLegalHold",
            description = "201 and one LegalHoldPlaced event for a new hold; 200 and no event when the record is "
                    + "already held")
    public ResponseEntity<ApiResponse<LegalHoldResponse>> placeHold(
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody LegalHoldRequest request) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        LegalHoldService.PlaceResult result = legalHoldService.place(authenticated, request);
        LegalHoldResponse body = LegalHoldResponse.of(result.hold());
        return result.created()
                ? ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(body, "Legal hold placed"))
                : ResponseEntity.ok(ApiResponse.success(body, "Record is already under legal hold"));
    }

    @PostMapping("/legal-holds/{holdId}/release")
    @Operation(summary = "ReleaseLegalHold", description = "Keeps the hold row and records who released it and why")
    public ApiResponse<LegalHoldResponse> releaseHold(
            @PathVariable String holdId,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody LegalHoldReleaseRequest request) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        return ApiResponse.success(legalHoldService.release(authenticated, holdId, request), "Legal hold released");
    }
}
