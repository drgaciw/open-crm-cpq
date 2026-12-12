package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentPayload;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichInput;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichResponse;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.ai.task.AgentTask;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * On-demand "Re-enrich" endpoints for DRG-513 contacts and organizations.
 *
 * <p>Tenant identity comes strictly from the verified JWT via {@link SecurityUtils}. Enrichment is
 * disabled by default and fails closed with HTTP {@code 403 ENRICHMENT_DISABLED} until the tenant
 * is explicitly enabled after passing the evaluation harness gate.
 */
@RestController
@RequestMapping("/api/v1/ai/enrichment")
public class EnrichmentController {

    public static final String ENRICHMENT_DISABLED_CODE = "ENRICHMENT_DISABLED";
    public static final String INVALID_SUBJECT_CODE = "INVALID_ENRICHMENT_SUBJECT";
    public static final String INVALID_EVENT_CODE = "INVALID_ENRICHMENT_EVENT";
    public static final String TENANT_REQUIRED_CODE = "TENANT_REQUIRED";
    public static final String AUTH_REQUIRED_CODE = "AUTHENTICATION_REQUIRED";
    public static final String INTERNAL_ROLE_REQUIRED_CODE = "INTERNAL_ROLE_REQUIRED";
    private static final String INTERNAL_INVOKE_AUTHORITY = EntraRoleAuthorities.authorityFor("Internal.Invoke");

    private final EnrichmentEventTrigger trigger;
    private final EnrichmentProperties properties;

    public EnrichmentController(EnrichmentEventTrigger trigger, EnrichmentProperties properties) {
        this.trigger = trigger;
        this.properties = properties;
    }

    @PostMapping("/contacts/{contactId}/re-enrich")
    public ResponseEntity<ApiResponse<ReEnrichResponse>> reEnrichContact(
            @PathVariable long contactId,
            @RequestBody(required = false) ReEnrichInput input) {
        return handleReEnrich(SubjectType.CONTACT, contactId, input);
    }

    @PostMapping("/organizations/{organizationId}/re-enrich")
    public ResponseEntity<ApiResponse<ReEnrichResponse>> reEnrichOrganization(
            @PathVariable long organizationId,
            @RequestBody(required = false) ReEnrichInput input) {
        return handleReEnrich(SubjectType.ORGANIZATION, organizationId, input);
    }

    @PostMapping("/internal/events/contact-created")
    public ResponseEntity<ApiResponse<ReEnrichResponse>> ingestContactCreatedEvent(
            @RequestBody(required = false) String eventJson) {
        return handleInternalCreationEvent(eventJson, trigger::handleContactCreatedEvent);
    }

    @PostMapping("/internal/events/organization-created")
    public ResponseEntity<ApiResponse<ReEnrichResponse>> ingestOrganizationCreatedEvent(
            @RequestBody(required = false) String eventJson) {
        return handleInternalCreationEvent(eventJson, trigger::handleOrganizationCreatedEvent);
    }

    private ResponseEntity<ApiResponse<ReEnrichResponse>> handleInternalCreationEvent(
            String eventJson,
            Function<String, Optional<AgentTask>> handler) {
        Optional<Caller> callerOpt = SecurityUtils.getCurrentCaller();
        if (callerOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Authenticated caller required", AUTH_REQUIRED_CODE, null));
        }
        if (!callerOpt.get().authorities().contains(INTERNAL_INVOKE_AUTHORITY)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Internal.Invoke role is required", INTERNAL_ROLE_REQUIRED_CODE, null));
        }
        Optional<AgentTask> enqueued;
        try {
            enqueued = handler.apply(eventJson);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(ex.getMessage(), INVALID_EVENT_CODE, null));
        }
        if (enqueued.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error(
                            "Enrichment is disabled for this tenant until evaluation precision gates pass",
                            ENRICHMENT_DISABLED_CODE, null));
        }
        AgentTask task = enqueued.get();
        ReEnrichResponse response = new ReEnrichResponse(
                task.getId(),
                task.getKind(),
                task.getSubjectType(),
                task.getSubjectId(),
                "ENQUEUED");
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.success(response, "Enrichment task enqueued"));
    }

    private ResponseEntity<ApiResponse<ReEnrichResponse>> handleReEnrich(
            SubjectType subjectType, long subjectId, ReEnrichInput input) {
        if (!SecurityUtils.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Authenticated caller required", AUTH_REQUIRED_CODE, null));
        }
        String tenantId = SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> t != null && !t.isBlank())
                .orElse(null);
        if (tenantId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error("Verified tenant claim (tid) is required", TENANT_REQUIRED_CODE, null));
        }
        if (!properties.isEnabledForTenant(tenantId)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(ApiResponse.error(
                            "Enrichment is disabled for this tenant until evaluation precision gates pass",
                            ENRICHMENT_DISABLED_CODE, null));
        }
        if (subjectId <= 0L) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error("subjectId must be positive", INVALID_SUBJECT_CODE, null));
        }
        EnrichmentPayload payload = input == null
                ? new EnrichmentPayload(null, null, null, List.of(), "Re-enrich requested")
                : new EnrichmentPayload(input.subjectName(), input.domain(), input.email(),
                input.sourceUrls(), input.reason() != null ? input.reason() : "Re-enrich requested");
        AgentTask task = trigger.enqueueReEnrich(tenantId, subjectType, subjectId, payload);
        ReEnrichResponse response = new ReEnrichResponse(
                task.getId(),
                task.getKind(),
                task.getSubjectType(),
                task.getSubjectId(),
                "ENQUEUED");
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.success(response, "Enrichment task enqueued"));
    }
}
