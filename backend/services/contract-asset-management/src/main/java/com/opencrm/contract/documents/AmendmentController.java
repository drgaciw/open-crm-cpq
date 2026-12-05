package com.opencrm.contract.documents;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.web.CorrelationIdFilter;
import com.opencrm.contract.domain.documents.ActorType;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * CAM amendment HTTP API. No gateway route is registered and no role is granted.
 * Ownership checks are not delivered, so these endpoints are not released.
 */
@RestController
public class AmendmentController {

    private final AmendmentDocumentService documents;
    private final AmendmentRevisionService revisions;

    public AmendmentController(AmendmentDocumentService documents, AmendmentRevisionService revisions) {
        this.documents = documents;
        this.revisions = revisions;
    }

    @PostMapping("/api/v1/contracts/{contractId}/amendments")
    public ResponseEntity<ApiResponse<AmendmentView>> create(@PathVariable UUID contractId,
                                                             @RequestBody CreateAmendment body,
                                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                             HttpServletRequest request) {
        AmendmentOutcome outcome = documents.createForHttp(contractId, body, context(request, idempotencyKey));
        return respond(outcome, HttpStatus.CREATED);
    }

    @GetMapping("/api/v1/amendments/{amendmentId}")
    public ApiResponse<AmendmentView> get(@PathVariable UUID amendmentId, HttpServletRequest request) {
        return ApiResponse.success(documents.getForTenant(amendmentId, context(request, "read")));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}/revisions")
    public ResponseEntity<ApiResponse<AmendmentView>> open(@PathVariable UUID amendmentId,
                                                           @RequestBody OpenRevision body,
                                                           @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                           HttpServletRequest request) {
        return respond(revisions.openForHttp(amendmentId, body, context(request, idempotencyKey)), HttpStatus.CREATED);
    }

    // The priced-write HTTP route is held until pricing-owned decision evidence can be verified.
    // AmendmentRevisionService retains the unreleased workflow scaffold for integration development.

    @PostMapping("/api/v1/amendments/{amendmentId}:submit")
    public ApiResponse<AmendmentView> submit(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             HttpServletRequest request) {
        return ApiResponse.success(documents.submit(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}:record-approval")
    public ApiResponse<AmendmentView> approve(@PathVariable UUID amendmentId, @RequestBody ApprovalBody body,
                                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                                              HttpServletRequest request) {
        return ApiResponse.success(documents.recordApproval(amendmentId, body.version(), body.approvalRef(),
                context(request, idempotencyKey)));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}:accept")
    public ApiResponse<AmendmentView> accept(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             HttpServletRequest request) {
        return ApiResponse.success(documents.accept(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}:execute")
    public ApiResponse<AmendmentView> execute(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                                              HttpServletRequest request) {
        return ApiResponse.success(documents.execute(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}:withdraw")
    public ApiResponse<AmendmentView> withdraw(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                               @RequestHeader("Idempotency-Key") String idempotencyKey,
                                               HttpServletRequest request) {
        return ApiResponse.success(documents.withdraw(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/api/v1/amendments/{amendmentId}:send-for-signature")
    public ApiResponse<AmendmentView> sendForSignature(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                                       @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                       HttpServletRequest request) {
        return ApiResponse.success(documents.sendForSignature(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    private static ResponseEntity<ApiResponse<AmendmentView>> respond(AmendmentOutcome outcome, HttpStatus created) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(outcome.replayed() ? HttpStatus.OK : created);
        if (outcome.replayed()) {
            builder.header("Idempotent-Replayed", "true");
        }
        return builder.body(ApiResponse.success(outcome.view()));
    }

    private static CommandContext context(HttpServletRequest request, String idempotencyKey) {
        return new CommandContext(tenantId(request), header(request, "X-Caller-Id"),
                idempotencyKey, header(request, "X-Actor-Id"), actorType(request),
                header(request, "X-Actor-Role"), correlationId(request));
    }

    /**
     * DRG-303: the id {@link CorrelationIdFilter} resolved (inbound when safe, else minted), never the raw header.
     * Only with the filter turned off can it be missing, and then the header stays required.
     */
    private static String correlationId(HttpServletRequest request) {
        String resolved = CorrelationIdFilter.resolvedId(request);
        if (resolved == null) {
            throw new BusinessException(CorrelationIdFilter.HEADER + " is required", HttpStatus.BAD_REQUEST,
                    "VALIDATION_REJECTED");
        }
        return resolved;
    }

    private static UUID tenantId(HttpServletRequest request) {
        String raw = header(request, "X-Tenant-Id");
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("X-Tenant-Id must be a UUID", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
    }

    private static ActorType actorType(HttpServletRequest request) {
        String raw = header(request, "X-Actor-Type");
        try {
            return ActorType.valueOf(raw);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("X-Actor-Type is not a known actor type", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
    }

    private static String header(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        if (value == null || value.isBlank()) {
            throw new BusinessException(name + " is required", HttpStatus.BAD_REQUEST, "VALIDATION_REJECTED");
        }
        return value;
    }

    public record ApprovalBody(int version, String approvalRef) {
    }
}
