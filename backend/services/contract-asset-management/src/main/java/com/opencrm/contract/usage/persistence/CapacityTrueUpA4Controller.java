package com.opencrm.contract.usage.persistence;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.A4AssessmentRecord;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.AssessA4SnapshotCommand;
import com.opencrm.contract.usage.persistence.CapacityTrueUpA4Models.AuthorizedCorrectionCommand;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * DRG-1034 (Pricing A4 / F6) &amp; DRG-570 REST controller for attested-snapshot true-up assessment,
 * linked authorized correction revisions, and immutable assessment reads.
 */
@RestController
@RequestMapping(CapacityTrueUpA4Controller.BASE_PATH)
public class CapacityTrueUpA4Controller {

    public static final String BASE_PATH = "/api/v1/contracts/true-up-a4";

    private final CapacityTrueUpA4Service service;

    public CapacityTrueUpA4Controller(CapacityTrueUpA4Service service) {
        this.service = service;
    }

    @PostMapping("/snapshots/{snapshotId}/assess")
    public ResponseEntity<ApiResponse<A4AssessmentRecord>> assessSnapshot(
            @PathVariable UUID snapshotId,
            @RequestBody AssessA4SnapshotCommand cmd) {
        CallerContext caller = requireCaller();
        A4AssessmentRecord record = service.assessFirstPeriod(
                caller.tenantId(), snapshotId, caller.actor(),
                cmd.entitlement(), cmd.currency(), cmd.assessmentDate(),
                cmd.policyLayers(), cmd.isNewContractTerms());
        return ResponseEntity.ok(ApiResponse.success(record, record.state().name()));
    }

    @PostMapping("/assessments/{assessmentId}/corrections")
    public ResponseEntity<ApiResponse<A4AssessmentRecord>> submitCorrection(
            @PathVariable UUID assessmentId,
            @RequestBody AuthorizedCorrectionCommand cmd) {
        CallerContext caller = requireCaller();
        A4AssessmentRecord revision = service.submitAuthorizedCorrection(
                caller.tenantId(), assessmentId, cmd.correctedSnapshotId(),
                cmd.correctionApprovalRef(), cmd.approverActor(), caller.actor(),
                cmd.entitlement(), cmd.currency(), cmd.assessmentDate(),
                cmd.policyLayers(), cmd.isNewContractTerms());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(revision, revision.state().name()));
    }

    @GetMapping("/assessments/{assessmentId}")
    public ResponseEntity<ApiResponse<A4AssessmentRecord>> getAssessment(@PathVariable UUID assessmentId) {
        CallerContext caller = requireCaller();
        return ResponseEntity.ok(ApiResponse.success(service.getAssessmentById(caller.tenantId(), assessmentId)));
    }

    @GetMapping("/assessments/{assessmentId}/revisions")
    public ResponseEntity<ApiResponse<List<A4AssessmentRecord>>> listRevisions(@PathVariable UUID assessmentId) {
        CallerContext caller = requireCaller();
        return ResponseEntity.ok(ApiResponse.success(service.listRevisions(caller.tenantId(), assessmentId)));
    }

    private record CallerContext(UUID tenantId, String actor) {
    }

    private static CallerContext requireCaller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            throw tenantRequired();
        }
        String tid = jwt.getToken().getClaimAsString("tid");
        UUID tenantId;
        try {
            if (tid == null || tid.isBlank()) {
                throw new IllegalArgumentException("missing tid");
            }
            tenantId = UUID.fromString(tid.trim());
        } catch (IllegalArgumentException ex) {
            throw tenantRequired();
        }
        String actor = jwt.getToken().getSubject();
        if (actor == null || actor.isBlank()) {
            actor = jwt.getName();
        }
        if (actor == null || actor.isBlank()) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, CapacityTrueUpA4Service.ACTOR_REQUIRED);
        }
        return new CallerContext(tenantId, actor.trim());
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token",
                HttpStatus.FORBIDDEN, CapacityTrueUpA4Service.TENANT_REQUIRED);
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
