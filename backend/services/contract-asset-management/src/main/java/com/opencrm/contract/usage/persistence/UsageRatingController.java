package com.opencrm.contract.usage.persistence;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.stream.Collectors;

/**
 * DRG-471 / DRG-569 fail-closed DTO-only REST API for period usage rating, capacity true-up assessment,
 * and usage summary queries.
 *
 * <p>Writes ({@code POST /rate}, {@code POST /true-up}) require {@code Admin}; reads and dry-run previews
 * ({@code GET /summary}, {@code GET /rated/{id}}, {@code POST /true-up/preview}) allow commercial roles
 * ({@code CPQ.User}, {@code DealDesk}, {@code SalesVP}, {@code CFO}, {@code Admin}). Verified JWT UUID
 * {@code tid} is mandatory ({@code 403 TENANT_REQUIRED}).</p>
 */
@RestController
@RequestMapping(UsageRatingController.BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Usage Rating & True-Up", description = "Period usage rating (DRG-471), capacity true-up (DRG-569), and usage summary")
public class UsageRatingController {

    public static final String BASE_PATH = "/api/v1/contracts/usage-rating";

    private final UsageRatingPersistenceService service;
    private final ObjectProvider<VerifiedTrueUpService> verifiedTrueUps;

    @PostMapping("/rate")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "RateUsage",
            description = "Admin only. Rates ingested usage for a billing period atomically with UsageRated outbox & BC-20 audit. Returns 409 PERIOD_FROZEN if already finalized.")
    public ApiResponse<RatedUsagePeriodDto> ratePeriod(@Valid @RequestBody RateUsagePeriodRequest request) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.ratePeriod(caller.tenantId(), caller.actor(), request),
                "Usage period rated successfully");
    }

    @PostMapping("/true-up")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "EvaluateTrueUp",
            description = "Admin only. Prices an attested FROZEN snapshot, pins snapshotId and content hash, and persists the assessment with BC-20 audit. Unfrozen, unattested, disputed, or incomplete snapshots are rejected.")
    public ApiResponse<CapacityTrueUpAssessmentDto> evaluateTrueUp(@Valid @RequestBody EvaluateTrueUpRequest request) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.evaluateTrueUp(caller.tenantId(), caller.actor(), request),
                "Capacity true-up evaluated successfully");
    }

    @PostMapping("/true-up/corrections")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "CorrectTrueUp",
            description = "Admin only. Writes a linked correction revision from a new attested frozen snapshot. The original assessment and original snapshot evidence stay immutable.")
    public ApiResponse<CapacityTrueUpAssessmentDto> correctTrueUp(@Valid @RequestBody CorrectTrueUpRequest request) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.correctTrueUp(caller.tenantId(), caller.actor(), request),
                "Capacity true-up correction recorded");
    }

    @PostMapping("/true-up/snapshots/{snapshotId}")
    @Operation(summary = "Assess a frozen snapshot using verified contract terms",
            description = "Admin only. Retries return the saved result. REVIEW and CLOSED do not issue a charge; PROPOSED does not issue a credit.")
    public ResponseEntity<ApiResponse<VerifiedTrueUpService.Assessment>> assessSnapshot(
            @PathVariable UUID snapshotId, @RequestBody(required = false) byte[] body) {
        CallerContext caller = requireCaller();
        VerifiedTrueUpService ledger = verifiedTrueUps.getIfAvailable();
        if (ledger == null) {
            return ResponseEntity.notFound().build();
        }
        if (body != null && body.length != 0) {
            return ResponseEntity.badRequest().build();
        }
        var assessment = ledger.assess(caller.tenantId(), snapshotId, caller.actor());
        return ResponseEntity.ok(ApiResponse.success(assessment, assessment.state().name()));
    }

    @PostMapping("/true-up/preview")
    @Operation(summary = "PreviewTrueUp",
            description = "Commercial roles + Admin. Read-only dry-run of an attested FROZEN snapshot; persists zero assessments and zero audit entries.")
    public ApiResponse<CapacityTrueUpPreviewDto> previewTrueUp(@Valid @RequestBody EvaluateTrueUpRequest request) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.previewTrueUp(caller.tenantId(), request),
                "Capacity true-up preview computed successfully");
    }

    @GetMapping("/summary")
    @Operation(summary = "GetUsageSummary",
            description = "Commercial roles + Admin. Returns tenant-scoped usage summary for a subscription (optional metricCode filter).")
    public ApiResponse<UsageSummaryDto> getSummary(
            @RequestParam(required = false) String subscriptionId,
            @RequestParam(required = false) String metricCode) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.getUsageSummary(caller.tenantId(), subscriptionId, metricCode));
    }

    @GetMapping("/rated/{id}")
    @Operation(summary = "GetRatedUsagePeriod",
            description = "Commercial roles + Admin. Returns one rated usage period strictly within caller's tenant. Cross-tenant returns 404.")
    public ApiResponse<RatedUsagePeriodDto> getRatedPeriod(@PathVariable UUID id) {
        CallerContext caller = requireCaller();
        return ApiResponse.success(service.getRatedPeriod(caller.tenantId(), id));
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
        return new CallerContext(tenantId, actor == null || actor.isBlank() ? "unknown" : actor);
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token",
                HttpStatus.FORBIDDEN, UsageRatingPersistenceService.TENANT_REQUIRED_CODE);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> fieldError.getField())
                .distinct()
                .collect(Collectors.joining(", "));
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Validation failed for fields: " + details,
                UsageRatingPersistenceService.VALIDATION_ERROR,
                MDC.get("traceId")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleUnreadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest().body(ApiResponse.error(
                "Malformed usage rating request",
                "MALFORMED_REQUEST",
                MDC.get("traceId")));
    }
}
