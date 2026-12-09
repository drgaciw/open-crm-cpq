package com.opencrm.contract.workqueue;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.contract.visibility.CallerVisibilityProfile;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.QueueAssignmentResponse;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.UpdateQueueAssignmentRequest;
import com.opencrm.contract.workqueue.LifecycleWorkQueueDtos.WorkQueueListResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-597 shared lifecycle-changes work queue REST API.
 *
 * <p>Mounted strictly on {@code /api/v1/lifecycle-changes} with saved-view {@code queue} presets
 * ({@code RENEWALS} and {@code AMENDMENTS}) partitioning shared {@code amendment_documents} rows
 * without introducing separate queue endpoints or duplicate tables.</p>
 */
@RestController
@RequestMapping(LifecycleWorkQueueController.PATH)
@Tag(name = "Lifecycle Work Queues", description = "DRG-597 shared Renewals and Amendments work queues")
public class LifecycleWorkQueueController {

    public static final String PATH = "/api/v1/lifecycle-changes";

    private final LifecycleWorkQueueService service;

    public LifecycleWorkQueueController(LifecycleWorkQueueService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(summary = "ListLifecycleWorkQueue",
            description = "Lists shared amendment_documents rows for the RENEWALS or AMENDMENTS work queue preset.")
    public ApiResponse<WorkQueueListResponse> listQueue(
            @RequestParam("queue") WorkQueuePreset queue,
            @RequestParam(value = "includeTerminal", defaultValue = "false") boolean includeTerminal,
            Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        return ApiResponse.success(
                service.listQueue(tenantId, caller, queue, includeTerminal),
                "Work queue retrieved");
    }

    @PutMapping("/{documentId}/assignment")
    @Operation(summary = "UpdateLifecycleWorkQueueAssignment",
            description = "Owner-only (or Admin break-glass) update of queue assignee and clearable due date.")
    public ApiResponse<QueueAssignmentResponse> updateAssignment(
            @PathVariable UUID documentId,
            @RequestBody(required = false) UpdateQueueAssignmentRequest request,
            Authentication authentication) {
        UUID tenantId = CallerTenant.required();
        CallerVisibilityProfile caller = CallerVisibilityProfile.fromAuthentication(authentication);
        return ApiResponse.success(
                service.updateAssignment(tenantId, caller, documentId, request),
                "Work queue assignment updated");
    }
}
