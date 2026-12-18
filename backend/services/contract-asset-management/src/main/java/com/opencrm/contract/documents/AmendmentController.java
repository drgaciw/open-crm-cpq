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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import com.opencrm.contract.security.CallerTenant;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * CAM amendment HTTP API. No gateway route is registered. Roles are set in {@code CamRoleSecurityConfiguration};
 * tenant, caller and actor come from the verified token (DRG-958), never from {@code X-Tenant-Id}, {@code X-Caller-Id}
 * or {@code X-Actor-*}. Contract or account ownership checks are not delivered, so these endpoints are not released.
 */
@RestController
@RequestMapping("/api/v1")
public class AmendmentController {

    private final AmendmentDocumentService documents;
    private final AmendmentRevisionService revisions;

    public AmendmentController(AmendmentDocumentService documents, AmendmentRevisionService revisions) {
        this.documents = documents;
        this.revisions = revisions;
    }

    @GetMapping("/contracts/{contractId}/amendments")
    public ApiResponse<AmendmentPageView> listByContract(@PathVariable UUID contractId,
                                                         @RequestParam(name = "page", defaultValue = "0") int page,
                                                         @RequestParam(name = "size", defaultValue = "20") int size,
                                                         HttpServletRequest request) {
        return ApiResponse.success(documents.listByContractForTenant(contractId, page, size, context(request, "read")));
    }

    @PostMapping("/contracts/{contractId}/amendments")
    public ResponseEntity<ApiResponse<AmendmentView>> create(@PathVariable UUID contractId,
                                                             @RequestBody CreateAmendment body,
                                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                             HttpServletRequest request) {
        AmendmentOutcome outcome = documents.createForHttp(contractId, body, context(request, idempotencyKey));
        return respond(outcome, HttpStatus.CREATED);
    }

    @GetMapping("/amendments/{amendmentId}")
    public ApiResponse<AmendmentView> get(@PathVariable UUID amendmentId, HttpServletRequest request) {
        return ApiResponse.success(documents.getForTenant(amendmentId, context(request, "read")));
    }

    @PostMapping("/amendments/{amendmentId}/revisions")
    public ResponseEntity<ApiResponse<AmendmentView>> open(@PathVariable UUID amendmentId,
                                                           @RequestBody OpenRevision body,
                                                           @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                           HttpServletRequest request) {
        return respond(revisions.openForHttp(amendmentId, body, context(request, idempotencyKey)), HttpStatus.CREATED);
    }

    // The priced-write HTTP route is held until pricing-owned decision evidence can be verified.
    // AmendmentRevisionService retains the unreleased workflow scaffold for integration development.

    @PostMapping("/amendments/{amendmentId}:submit")
    public ApiResponse<AmendmentView> submit(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             HttpServletRequest request) {
        return ApiResponse.success(documents.submit(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/amendments/{amendmentId}:record-approval")
    public ApiResponse<AmendmentView> approve(@PathVariable UUID amendmentId, @RequestBody ApprovalBody body,
                                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                                              HttpServletRequest request) {
        CommandContext context = context(request, idempotencyKey);
        if (context.actorType() != ActorType.USER) {
            throw new BusinessException("An approval is recorded by a person, not a service", HttpStatus.FORBIDDEN,
                    "APPROVER_MUST_BE_A_USER");
        }
        return ApiResponse.success(documents.recordApproval(amendmentId, body.version(),
                approvalRef(body.approvalRef()), context));
    }

    @PostMapping("/amendments/{amendmentId}:accept")
    public ApiResponse<AmendmentView> accept(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                             @RequestHeader("Idempotency-Key") String idempotencyKey,
                                             HttpServletRequest request) {
        return ApiResponse.success(documents.accept(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/amendments/{amendmentId}:execute")
    public ApiResponse<AmendmentView> execute(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                                              HttpServletRequest request) {
        return ApiResponse.success(documents.execute(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/amendments/{amendmentId}:withdraw")
    public ApiResponse<AmendmentView> withdraw(@PathVariable UUID amendmentId, @RequestBody VersionBody body,
                                               @RequestHeader("Idempotency-Key") String idempotencyKey,
                                               HttpServletRequest request) {
        return ApiResponse.success(documents.withdraw(amendmentId, body.version(), context(request, idempotencyKey)));
    }

    @PostMapping("/amendments/{amendmentId}:send-for-signature")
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

    /**
     * DRG-958: tenant, caller and actor come from the verified token, never from a header. A call with no token is 401;
     * a token without a GUID {@code tid} is 403 {@code TENANT_REQUIRED}. Only the idempotency key and correlation id
     * are caller input.
     */
    private static CommandContext context(HttpServletRequest request, String idempotencyKey) {
        UUID tenant = CallerTenant.required();
        Caller caller = SecurityUtils.getCurrentCaller()
                .orElseThrow(() -> new BusinessException("Authentication is required", HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED"));
        ActorType type = caller instanceof Caller.User ? ActorType.USER : ActorType.SERVICE;
        String roles = caller.authorities().stream().filter(a -> a.startsWith("ROLE_")).sorted()
                .collect(Collectors.joining(","));
        String role = roles.isEmpty() ? "none" : roles.length() > 255 ? roles.substring(0, 255) : roles;
        return new CommandContext(tenant, caller.actorId(), idempotencyKey, caller.actorId(), type, role,
                correlationId(request));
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

    private static final Pattern APPROVAL_REF = Pattern.compile("[A-Za-z0-9._:/-]{1,128}");

    /** The reference is free text from the caller, so only its shape is checked here; see the DRG-958 brief. */
    private static String approvalRef(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (!APPROVAL_REF.matcher(value).matches()) {
            throw new BusinessException("approvalRef is not a valid reference", HttpStatus.BAD_REQUEST,
                    "VALIDATION_REJECTED");
        }
        return value;
    }

    public record ApprovalBody(int version, String approvalRef) {
    }
}
