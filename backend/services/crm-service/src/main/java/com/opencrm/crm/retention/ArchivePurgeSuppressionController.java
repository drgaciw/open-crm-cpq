package com.opencrm.crm.retention;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordArchiveResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordPurgeRequest;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.RecordPurgeResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressContactRequest;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressDomainRequest;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedContactResponse;
import com.opencrm.crm.retention.ArchivePurgeSuppressionDtos.SuppressedDomainResponse;
import com.opencrm.security.CurrentActor;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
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
 * Archive, restore, retention/on-demand purge, and hashed suppression list routes (DRG-516 / ADR-033).
 *
 * <p>Mounted under {@code /api/v1/retention/**} so every route inherits the existing ADR-016 {@code Admin}-only
 * rule registered by {@link RetentionSecurityConfiguration}. Tenant is resolved strictly from the verified JWT
 * {@code tid} claim.
 */
@RestController
@Validated
@RequestMapping(RetentionController.PATH)
@RequiredArgsConstructor
@Tag(name = "Archive, purge, and suppression", description = "Record archive/restore, legal-hold gated purge, and suppression lists")
public class ArchivePurgeSuppressionController {

    private final RecordArchiveService archiveService;
    private final RecordPurgeService purgeService;
    private final SuppressionListService suppressionListService;
    private final CurrentActor currentActor;

    @PostMapping("/records/{recordType}/{recordId}/archive")
    @Operation(summary = "Reversibly archive a CRM record")
    public ApiResponse<RecordArchiveResponse> archive(
            @PathVariable String recordType,
            @PathVariable String recordId,
            @RequestParam(required = false) String tenant) {
        String verifiedTenant = requireVerifiedTenant(tenant);
        return ApiResponse.success(archiveService.archive(verifiedTenant, recordType, recordId), "Record archived");
    }

    @PostMapping("/records/{recordType}/{recordId}/restore")
    @Operation(summary = "Restore an archived CRM record back to active state")
    public ApiResponse<RecordArchiveResponse> restore(
            @PathVariable String recordType,
            @PathVariable String recordId,
            @RequestParam(required = false) String tenant) {
        String verifiedTenant = requireVerifiedTenant(tenant);
        return ApiResponse.success(archiveService.restore(verifiedTenant, recordType, recordId), "Record restored");
    }

    @PostMapping("/records/{recordType}/{recordId}/purge")
    @Operation(summary = "Irreversibly purge a CRM record (retention-due or on-demand erasure), gated by legal holds")
    public ApiResponse<RecordPurgeResponse> purge(
            @PathVariable String recordType,
            @PathVariable String recordId,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody RecordPurgeRequest request) {
        String verifiedTenant = requireVerifiedTenant(tenant);
        RecordPurgeResponse response = purgeService.purge(
                verifiedTenant, recordType, recordId, request.onDemand(), request.reason());
        return ApiResponse.success(response, "Record purged");
    }

    @GetMapping("/suppressions/contacts")
    @Operation(summary = "List tenant-scoped hashed contact email suppressions (no plaintext emails)")
    public ApiResponse<List<SuppressedContactResponse>> listSuppressedContacts(
            @RequestParam(required = false) String tenant) {
        return ApiResponse.success(suppressionListService.listSuppressedContacts(requireVerifiedTenant(tenant)));
    }

    @PostMapping("/suppressions/contacts")
    @Operation(summary = "Suppress a contact email by SHA-256 hash")
    public ResponseEntity<ApiResponse<SuppressedContactResponse>> suppressContact(
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody SuppressContactRequest request) {
        String verifiedTenant = requireVerifiedTenant(tenant);
        String actor = RetentionActors.require(currentActor);
        SuppressedContactResponse created = suppressionListService.suppressEmail(
                verifiedTenant, request.email(), request.reason(), actor);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Contact email suppressed"));
    }

    @GetMapping("/suppressions/domains")
    @Operation(summary = "List tenant-scoped normalized domain suppressions")
    public ApiResponse<List<SuppressedDomainResponse>> listSuppressedDomains(
            @RequestParam(required = false) String tenant) {
        return ApiResponse.success(suppressionListService.listSuppressedDomains(requireVerifiedTenant(tenant)));
    }

    @PostMapping("/suppressions/domains")
    @Operation(summary = "Suppress a normalized email domain")
    public ResponseEntity<ApiResponse<SuppressedDomainResponse>> suppressDomain(
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody SuppressDomainRequest request) {
        String verifiedTenant = requireVerifiedTenant(tenant);
        String actor = RetentionActors.require(currentActor);
        SuppressedDomainResponse created = suppressionListService.suppressDomain(
                verifiedTenant, request.domain(), request.reason(), actor);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Domain suppressed"));
    }

    private static String requireVerifiedTenant(String requestedTenant) {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "Authenticated user is required",
                        HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED"));
        String tid = user.getTenantId();
        if (tid == null || tid.isBlank()) {
            throw new BusinessException(
                    "Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN,
                    "TENANT_REQUIRED");
        }
        String verified = tid.strip();
        if (requestedTenant != null && !requestedTenant.isBlank()
                && !verified.equals(requestedTenant.strip())) {
            throw new BusinessException(
                    "Tenant does not match the verified token",
                    HttpStatus.FORBIDDEN,
                    "TENANT_MISMATCH");
        }
        return verified;
    }
}
