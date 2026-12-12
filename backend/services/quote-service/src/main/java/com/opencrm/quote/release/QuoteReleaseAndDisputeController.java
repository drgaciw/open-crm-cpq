package com.opencrm.quote.release;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.quote.continuation.AmendmentMappingDisputeService;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.AmendmentLineMapping;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.ContinuationRelationshipDecision;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeHistoryRecord;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.DisputeMappingCommand;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.EvaluateRelationshipCommand;
import com.opencrm.quote.continuation.ContinuationRelationshipModels.ResolveDisputeCommand;
import com.opencrm.quote.continuation.ContinuationRelationshipService;
import com.opencrm.quote.release.CommercialReleaseModels.BindQuoteReleaseCommand;
import com.opencrm.quote.release.CommercialReleaseModels.CommercialReleaseRecord;
import com.opencrm.quote.release.CommercialReleaseModels.PublishReleaseCommand;
import com.opencrm.quote.release.CommercialReleaseModels.QuoteRevisionReleaseBinding;
import com.opencrm.quote.release.CommercialReleaseModels.TransitionReleaseCommand;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Dedicated REST controller for DRG-421 (commercial release binding), DRG-576 (continuation
 * relationship decisions), and DRG-599 (amendment SKU mapping disputes).
 *
 * <p>Mounted on dedicated resource paths without altering {@code QuoteDto.java} or existing quote endpoints.</p>
 */
@RestController
public class QuoteReleaseAndDisputeController {

    private final CommercialReleaseService releaseService;
    private final ContinuationRelationshipService relationshipService;
    private final AmendmentMappingDisputeService disputeService;

    public QuoteReleaseAndDisputeController(
            CommercialReleaseService releaseService,
            ContinuationRelationshipService relationshipService,
            AmendmentMappingDisputeService disputeService) {
        this.releaseService = releaseService;
        this.relationshipService = relationshipService;
        this.disputeService = disputeService;
    }

    @PostMapping("/api/v1/commercial-releases/publish")
    public ResponseEntity<ApiResponse<CommercialReleaseRecord>> publish(@RequestBody PublishReleaseCommand cmd) {
        CommercialReleaseRecord created = releaseService.publishCandidate(
                requireTenant(), cmd.environment(), cmd.releaseKey(),
                cmd.catalogVersion(), cmd.bundleVersion(), cmd.schemaVersion(),
                cmd.ruleVersion(), cmd.priceBookVersion(), cmd.listPriceMultiplier(),
                requireActor(), cmd.idempotencyKey());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(created));
    }

    @PostMapping("/api/v1/commercial-releases/promote")
    public ResponseEntity<ApiResponse<CommercialReleaseRecord>> promote(@RequestBody TransitionReleaseCommand cmd) {
        CommercialReleaseRecord active = releaseService.promoteRelease(
                requireTenant(), cmd.environment(), cmd.releaseKey(), requireActor(), cmd.idempotencyKey());
        return ResponseEntity.ok(ApiResponse.success(active));
    }

    @PostMapping("/api/v1/commercial-releases/rollback")
    public ResponseEntity<ApiResponse<CommercialReleaseRecord>> rollback(@RequestBody TransitionReleaseCommand cmd) {
        CommercialReleaseRecord active = releaseService.rollbackRelease(
                requireTenant(), cmd.environment(), cmd.releaseKey(), requireActor(), cmd.idempotencyKey());
        return ResponseEntity.ok(ApiResponse.success(active));
    }

    @GetMapping("/api/v1/commercial-releases/active")
    public ResponseEntity<ApiResponse<CommercialReleaseRecord>> active(@RequestParam String environment) {
        return ResponseEntity.ok(ApiResponse.success(
                releaseService.resolveActiveRelease(requireTenant(), environment)));
    }

    @PostMapping("/api/v1/commercial-releases/bindings")
    public ResponseEntity<ApiResponse<QuoteRevisionReleaseBinding>> bindQuote(@RequestBody BindQuoteReleaseCommand cmd) {
        QuoteRevisionReleaseBinding binding = releaseService.bindQuoteRevision(
                requireTenant(), cmd.environment(), cmd.quoteNumber(), cmd.revisionNumber(),
                cmd.explicitReleaseKey(), cmd.pricingDependency(), cmd.quantity(), cmd.currency(),
                cmd.quoteValidUntil(), cmd.priceGuaranteeEndsAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(binding));
    }

    @PostMapping("/api/v1/continuation-relationships/evaluate")
    public ResponseEntity<ApiResponse<ContinuationRelationshipDecision>> evaluateRelationship(
            @RequestBody EvaluateRelationshipCommand cmd) {
        ContinuationRelationshipDecision decision = relationshipService.evaluateAndPersistLineDecision(
                requireTenant(), cmd.continuationId(), cmd.lineNumber(),
                cmd.sourceSku(), cmd.targetSku(), cmd.lifecycleIntent(),
                cmd.entitlementValid(), cmd.availableRelationships());
        return ResponseEntity.ok(ApiResponse.success(decision));
    }

    @GetMapping("/api/v1/continuation-relationships/{continuationId}")
    public ResponseEntity<ApiResponse<List<ContinuationRelationshipDecision>>> listRelationships(
            @PathVariable String continuationId) {
        return ResponseEntity.ok(ApiResponse.success(
                relationshipService.listDecisions(requireTenant(), continuationId)));
    }

    @PostMapping("/api/v1/amendment-mapping-disputes/{amendmentId}/lines/{lineNumber}/dispute")
    public ResponseEntity<ApiResponse<AmendmentLineMapping>> disputeLine(
            @PathVariable String amendmentId,
            @PathVariable int lineNumber,
            @RequestBody DisputeMappingCommand cmd) {
        AmendmentLineMapping contested = disputeService.disputeMapping(
                requireTenant(), amendmentId, lineNumber, requireActor(), cmd.actorRole(), cmd.reason());
        return ResponseEntity.ok(ApiResponse.success(contested));
    }

    @PostMapping("/api/v1/amendment-mapping-disputes/{amendmentId}/lines/{lineNumber}/resolve")
    public ResponseEntity<ApiResponse<AmendmentLineMapping>> resolveLine(
            @PathVariable String amendmentId,
            @PathVariable int lineNumber,
            @RequestBody ResolveDisputeCommand cmd) {
        AmendmentLineMapping resolved = disputeService.resolveDispute(
                requireTenant(), amendmentId, lineNumber, requireActor(), cmd.actorRole(),
                cmd.newTargetSku(), cmd.newMappingVersion(), cmd.resolutionReason());
        return ResponseEntity.ok(ApiResponse.success(resolved));
    }

    @GetMapping("/api/v1/amendment-mapping-disputes/{amendmentId}/history")
    public ResponseEntity<ApiResponse<List<DisputeHistoryRecord>>> history(@PathVariable String amendmentId) {
        return ResponseEntity.ok(ApiResponse.success(
                disputeService.getImmutableHistory(requireTenant(), amendmentId)));
    }

    private static String requireTenant() {
        String tenantId = SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> t != null && !t.isBlank())
                .orElse(null);
        if (tenantId == null) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, CommercialReleaseService.TENANT_REQUIRED);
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
                    HttpStatus.FORBIDDEN, CommercialReleaseService.ACTOR_REQUIRED);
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
