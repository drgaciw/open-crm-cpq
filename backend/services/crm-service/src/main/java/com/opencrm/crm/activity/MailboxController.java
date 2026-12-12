package com.opencrm.crm.activity;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.activity.MailboxDtos.AutoCaptureSettingRequest;
import com.opencrm.crm.activity.MailboxDtos.ConnectMailboxRequest;
import com.opencrm.crm.activity.MailboxDtos.ContactCaptureSuggestionResponse;
import com.opencrm.crm.activity.MailboxDtos.MailboxConnectionResponse;
import com.opencrm.crm.activity.MailboxDtos.MailboxStatus;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncRequest;
import com.opencrm.crm.activity.MailboxDtos.MailboxSyncResponse;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * Per-user mailbox/calendar OAuth connection, incremental sync, activity body sharing,
 * and contact auto-capture suggestion review routes (DRG-521 & DRG-522 / ADR-030).
 */
@RestController
@Validated
@RequestMapping(MailboxController.PATH)
@RequiredArgsConstructor
@Tag(name = "Mailbox sync and auto-capture", description = "Per-user mailbox connections, incremental sync, body sharing, and contact capture suggestions")
public class MailboxController {

    static final String PATH = "/api/v1/mailbox";

    private final MailboxConnectionService connectionService;
    private final MailboxSyncService syncService;
    private final ContactAutoCaptureService autoCaptureService;

    @PostMapping("/connections")
    @Operation(summary = "Connect a per-user Google or Microsoft mailbox/calendar OAuth grant")
    public ResponseEntity<ApiResponse<MailboxConnectionResponse>> connect(
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody ConnectMailboxRequest request) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        MailboxConnectionResponse created = connectionService.connect(caller.tenantId(), caller.userId(), request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(created, "Mailbox connected"));
    }

    @GetMapping("/connections")
    @Operation(summary = "List the caller's mailbox connections (metadata only, zero tokens)")
    public ApiResponse<List<MailboxConnectionResponse>> listConnections(
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(connectionService.list(caller.tenantId(), caller.userId()));
    }

    @PutMapping("/connections/{id}/auto-capture")
    @Operation(summary = "Enable or disable automatic contact creation for this mailbox connection")
    public ApiResponse<MailboxConnectionResponse> updateAutoCapture(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody AutoCaptureSettingRequest request) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(
                connectionService.updateAutoCreate(caller.tenantId(), caller.userId(), id, request.autoCreate()),
                "Mailbox auto-capture setting updated");
    }

    @DeleteMapping("/connections/{id}")
    @Operation(summary = "Disconnect mailbox and delete stored encrypted OAuth tokens")
    public ApiResponse<MailboxConnectionResponse> disconnect(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(
                connectionService.disconnect(caller.tenantId(), caller.userId(), id),
                "Mailbox disconnected and tokens cleared");
    }

    @PostMapping("/connections/{id}/sync")
    @Operation(summary = "Run an incremental mailbox/calendar sync batch")
    public ResponseEntity<ApiResponse<MailboxSyncResponse>> sync(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant,
            @Valid @RequestBody(required = false) MailboxSyncRequest request) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        MailboxSyncResponse response = syncService.sync(caller.tenantId(), caller.userId(), id, request);
        if (MailboxStatus.THROTTLED.name().equals(response.status())) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(ApiResponse.<MailboxSyncResponse>builder()
                            .success(false)
                            .errorCode("MAILBOX_THROTTLED")
                            .message(response.lastError())
                            .data(response)
                            .build());
        }
        if (MailboxStatus.ERROR.name().equals(response.status())) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(ApiResponse.<MailboxSyncResponse>builder()
                            .success(false)
                            .errorCode("MAILBOX_PROVIDER_ERROR")
                            .message(response.lastError())
                            .data(response)
                            .build());
        }
        return ResponseEntity.ok(ApiResponse.success(response, "Mailbox sync completed"));
    }

    @PostMapping("/activities/{activityId}/share")
    @Operation(summary = "Explicitly share an ingested email/meeting activity body with other tenant users (owner only)")
    public ApiResponse<ActivityDto> shareActivityBody(
            @PathVariable Long activityId,
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(
                syncService.shareActivityBody(caller.tenantId(), caller.userId(), activityId),
                "Activity body shared");
    }

    @GetMapping("/connections/{id}/suggestions")
    @Operation(summary = "List pending/reviewed contact auto-capture suggestions for this mailbox connection")
    public ApiResponse<List<ContactCaptureSuggestionResponse>> listSuggestions(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(autoCaptureService.listSuggestions(caller.tenantId(), caller.userId(), id));
    }

    @PostMapping("/suggestions/{id}/approve")
    @Operation(summary = "Approve a pending contact capture suggestion and create the CRM contact")
    public ApiResponse<ContactCaptureSuggestionResponse> approveSuggestion(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(
                autoCaptureService.approveSuggestion(caller.tenantId(), caller.userId(), id),
                "Contact capture suggestion approved");
    }

    @PostMapping("/suggestions/{id}/dismiss")
    @Operation(summary = "Dismiss a pending contact capture suggestion")
    public ApiResponse<ContactCaptureSuggestionResponse> dismissSuggestion(
            @PathVariable Long id,
            @RequestParam(required = false) String tenant) {
        VerifiedCaller caller = requireVerifiedCaller(tenant);
        return ApiResponse.success(
                autoCaptureService.dismissSuggestion(caller.tenantId(), caller.userId(), id),
                "Contact capture suggestion dismissed");
    }

    private static VerifiedCaller requireVerifiedCaller(String requestedTenant) {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "Authenticated user is required",
                        HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED"));
        String userId = user.getUserId();
        if (userId == null || userId.isBlank()) {
            throw new BusinessException(
                    "Authenticated user id is missing",
                    HttpStatus.UNAUTHORIZED,
                    "ACTOR_REQUIRED");
        }
        String tid = user.getTenantId();
        if (tid == null || tid.isBlank()) {
            throw new BusinessException(
                    "Tenant is not on the verified token",
                    HttpStatus.FORBIDDEN,
                    "TENANT_REQUIRED");
        }
        String verifiedTenant = tid.strip();
        if (requestedTenant != null && !requestedTenant.isBlank()
                && !verifiedTenant.equals(requestedTenant.strip())) {
            throw new BusinessException(
                    "Tenant does not match the verified token",
                    HttpStatus.FORBIDDEN,
                    "TENANT_MISMATCH");
        }
        return new VerifiedCaller(verifiedTenant, userId.strip());
    }

    private record VerifiedCaller(String tenantId, String userId) {
    }
}
