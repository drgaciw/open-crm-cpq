package com.opencrm.ai.enrichment;

import com.opencrm.ai.enrichment.EnrichmentModels.EnrichmentPayload;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichInput;
import com.opencrm.ai.enrichment.EnrichmentModels.ReEnrichResponse;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.ai.task.AgentTask;
import com.opencrm.common.dto.ApiResponse;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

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
    public static final String TENANT_REQUIRED_CODE = "TENANT_REQUIRED";
    public static final String AUTH_REQUIRED_CODE = "AUTHENTICATION_REQUIRED";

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
