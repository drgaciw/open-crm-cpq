package com.opencrm.quote.evidence;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.CommercialDecisionAuditRecord;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.ImmutableAuditTraceView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RecordCommercialDecisionCommand;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.RevisionReplayView;
import com.opencrm.quote.evidence.CommercialDecisionAuditModels.StoredEvidenceReplayView;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DRG-612 (Decision A3.1..A3.4) dedicated REST controller for append-only commercial-decision audits,
 * offline immutable-ID traces, and stored capability/media evidence replay.
 *
 * <p>Disabled by default ({@code opencrm.quote.commercial-decision-audit.enabled=false}). Enabling the
 * flag is the owner's call.</p>
 */
@RestController
@RequestMapping(CommercialDecisionAuditController.BASE_PATH)
@ConditionalOnProperty(name = "opencrm.quote.commercial-decision-audit.enabled", havingValue = "true")
@Tag(name = "Commercial Decision Audit",
        description = "Quote-revision-bound commercial decision audit for pricing-rule outcomes")
public class CommercialDecisionAuditController {

    public static final String BASE_PATH = "/api/v1/commercial-decision-audits";

    private final CommercialDecisionAuditService service;

    public CommercialDecisionAuditController(CommercialDecisionAuditService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Record a commercial decision audit",
            description = "Append-only insert bound to tenant, subject and business revision. Duplicate evaluation ids are idempotent.")
    public ResponseEntity<ApiResponse<CommercialDecisionAuditRecord>> record(
            @RequestBody RecordCommercialDecisionCommand command) {
        CommercialDecisionAuditRecord saved = service.recordDecision(requireTenant(), requireActor(), command);
        HttpStatus status = saved.idempotentDuplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(ApiResponse.success(saved));
    }

    @GetMapping("/subjects/{subjectId}/revisions/{businessRevision}/trace")
    @Operation(summary = "Trace a quote revision by immutable ids",
            description = "Offline join of pricing calculation, governance verdict, authorization and applied line. Missing evidence is listed explicitly.")
    public ResponseEntity<ApiResponse<ImmutableAuditTraceView>> trace(
            @PathVariable String subjectId,
            @PathVariable int businessRevision) {
        return ResponseEntity.ok(ApiResponse.success(
                service.traceByImmutableIds(requireTenant(), subjectId, businessRevision)));
    }

    @GetMapping("/subjects/{subjectId}/revisions/{businessRevision}/replay")
    @Operation(summary = "Replay stored decisions for one quote revision",
            description = "Returns the exact stored decisions for that revision after later revisions exist. Does not resend raw evidence or fabricate missing links.")
    public ResponseEntity<ApiResponse<RevisionReplayView>> replayRevision(
            @PathVariable String subjectId,
            @PathVariable int businessRevision) {
        return ResponseEntity.ok(ApiResponse.success(
                service.replayRevision(requireTenant(), subjectId, businessRevision)));
    }

    @GetMapping("/{auditRecordId}/replay")
    @Operation(summary = "Replay stored capability evidence",
            description = "Replays stored capability and media provenance digests without resending raw evidence.")
    public ResponseEntity<ApiResponse<StoredEvidenceReplayView>> replay(@PathVariable UUID auditRecordId) {
        return ResponseEntity.ok(ApiResponse.success(
                service.replayStoredEvidence(requireTenant(), auditRecordId)));
    }

    private static String requireTenant() {
        String tenantId = SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> t != null && !t.isBlank())
                .orElse(null);
        if (tenantId == null) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, CommercialDecisionAuditService.TENANT_REQUIRED);
        }
        return tenantId.strip();
    }

    private static String requireActor() {
        String actorId = SecurityUtils.getCurrentUser()
                .map(UserContext::getUserId)
                .filter(u -> u != null && !u.isBlank())
                .orElse(null);
        if (actorId == null) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, CommercialDecisionAuditService.ACTOR_REQUIRED);
        }
        return actorId.strip();
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        return ResponseEntity.status(ex.getStatus())
                .body(ApiResponse.error(ex.getMessage(), ex.getErrorCode(), null));
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(ResourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(ex.getMessage(), "RESOURCE_NOT_FOUND", null));
    }
}
