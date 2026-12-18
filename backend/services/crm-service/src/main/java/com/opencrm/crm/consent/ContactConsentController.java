package com.opencrm.crm.consent;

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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Consent and privacy record for a contact (DRG-308 / BC-19-04). Routes sit under the existing
 * {@code /api/v1/contacts} gateway prefix. Tenant is the verified JWT {@code tid}, as for the fact ledger; an
 * optional {@code tenant} query value must match it.
 */
@RestController
@RequestMapping("/api/v1/contacts/{contactId}/consents")
@Validated
@RequiredArgsConstructor
@Tag(name = "Contact consent", description = "RecordConsent, RevokeConsent and the consent history of a contact")
public class ContactConsentController {

    private final ContactConsentService consentService;

    @PostMapping
    @Operation(summary = "Record consent for one purpose (RecordConsent)")
    public ResponseEntity<ApiResponse<ConsentResponse>> record(
            @PathVariable long contactId,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody RecordConsentRequest request) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(consentService.record(contactId, authenticated, request),
                        "Consent recorded"));
    }

    @PostMapping("/{purpose}/revoke")
    @Operation(summary = "Revoke consent for one purpose (RevokeConsent)")
    public ApiResponse<ConsentResponse> revoke(
            @PathVariable long contactId,
            @PathVariable String purpose,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody RevokeConsentRequest request) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        return ApiResponse.success(consentService.revoke(contactId, purpose, authenticated, request),
                "Consent revoked");
    }

    @GetMapping
    @Operation(summary = "Consent history of a contact in the caller's tenant, newest first")
    public ApiResponse<List<ConsentResponse>> history(
            @PathVariable long contactId,
            @RequestParam(required = false) String tenant) {
        String authenticated = FactTenantResolver.requireTenant(tenant);
        return ApiResponse.success(consentService.history(contactId, authenticated));
    }
}
