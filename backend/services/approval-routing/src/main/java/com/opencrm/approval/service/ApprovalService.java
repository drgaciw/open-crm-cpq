package com.opencrm.approval.service;

import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.dto.ApprovalRequestDto;
import com.opencrm.approval.dto.ApprovalSubmitRequest;
import com.opencrm.approval.mapper.ApprovalRequestMapper;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.ApprovalEscalatedEvent;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import com.opencrm.common.event.dto.ApprovalRejectedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Approval service with state machine transitions and event publishing.
 * Public API returns {@link ApprovalRequestDto} only — never the JPA entity.
 *
 * <p>Actors and authority (ADR-016 decisions 6 and 7):
 * <ul>
 *   <li>the requester is the verified caller, a person or {@code service:<client-id>};</li>
 *   <li>a decision needs a person whose app role satisfies the request's tier ({@link ApprovalAuthority}), who is not
 *       the requester. A service token cannot decide. The approver recorded is that person's {@code oid};</li>
 *   <li>only {@code dev} mode lets a request without a verified caller act; it is recorded as this service.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalService {

    private final ApprovalRequestRepository approvalRequestRepository;
    private final OutboxEventPublisher outboxEventPublisher;
    private final ApprovalRequestMapper approvalRequestMapper;
    private final CurrentActor currentActor;

    private ApprovalHistoryRecorder historyRecorder = ApprovalHistoryRecorder.noop();

    private Clock clock = Clock.systemUTC();

    /**
     * ISO-8601 text, not {@link Duration}: the approval security slice has no Boot conversion service.
     */
    @Value("${opencrm.approvals.sla-window:PT24H}")
    private String slaWindowText = "PT24H";

    private Duration slaWindow = Duration.ofHours(24);

    /** Present in the running service. Absent when a test constructs this class directly. */
    @Autowired(required = false)
    void attachHistory(ApprovalHistoryRecorder historyRecorder) {
        if (historyRecorder != null) {
            this.historyRecorder = historyRecorder;
        }
    }

    /** Tests and the escalation sweep pin the clock. Production uses {@link Clock#systemUTC()}. */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    void setSlaWindow(Duration slaWindow) {
        if (slaWindow != null && !slaWindow.isZero() && !slaWindow.isNegative()) {
            this.slaWindow = slaWindow;
        }
    }

    @PostConstruct
    void parseSlaWindow() {
        if (slaWindowText != null && !slaWindowText.isBlank()) {
            slaWindow = Duration.parse(slaWindowText.trim());
        }
    }

    /**
     * Create a PENDING approval for quote BFF orchestration (S2C-12).
     * Additive to {@link com.opencrm.approval.event.DiscountApprovalEventConsumer}.
     */
    public ApprovalRequestDto submit(ApprovalSubmitRequest request) {
        if (request == null) {
            throw new BusinessException("Approval submit request is required", "INVALID_APPROVAL_SUBMIT");
        }
        if (request.getQuoteId() == null || request.getQuoteId().isBlank()) {
            throw new BusinessException("quoteId is required", "INVALID_APPROVAL_SUBMIT");
        }

        QuoteApprovalTierMapper.MappedApproval mapped = QuoteApprovalTierMapper.map(request.getTier());
        if (request.getPricingFingerprint() != null && (!request.getPricingFingerprint().matches("[a-f0-9]{64}")
                || request.getGoverningPeriod() == null || request.getGoverningPeriod() < 1)) {
            throw new BusinessException("Invalid ramp approval binding", "INVALID_APPROVAL_SUBMIT");
        }

        ApprovalPrincipal.Scope scope = writeScope();
        // DRG-980: the caller is the allowlisted service. Its token's tenant must be the quote's tenant, else the
        // quote is not found; the requester is the person the service names.
        if (scope.enforced() && (request.getQuoteTenantId() == null
                || !scope.tenantId().equals(request.getQuoteTenantId().strip()))) {
            throw new ResourceNotFoundException("Quote", request.getQuoteId());
        }
        String requesterId = requireActingUser(request.getActingUserId());
        Instant submittedAt = clock.instant();
        ApprovalRequest entity = ApprovalRequest.builder()
                .quoteId(request.getQuoteId().trim())
                .lineId(request.getLineId())
                .approvalType(mapped.approvalType())
                .status(ApprovalStatus.PENDING)
                // DRG-980: no caller-supplied discount or margin figures are stored.
                .requestedDiscount(null)
                .marginDelta(null)
                .currencyCode(request.getCurrencyCode())
                .pricingFingerprint(request.getPricingFingerprint())
                .governingPeriod(request.getGoverningPeriod())
                .requesterId(requesterId)
                .submittedAt(submittedAt)
                .approvalTier(mapped.approvalTier())
                .reason(request.getReason() != null ? request.getReason() : "Quote approval submitted via BFF")
                .tenantId(scope.tenantId())
                .accountId(blankToNull(request.getActingAccountId()))
                // DRG-960: the escalation path and SLA deadline are the service's, never the caller's.
                .escalationPath(null)
                .slaDeadline(submittedAt.plus(slaWindow))
                .build();

        ApprovalRequest saved = approvalRequestRepository.save(entity);
        log.info("Created PENDING approval id={} quoteId={} tier={} type={}",
                saved.getId(), saved.getQuoteId(), saved.getApprovalTier(), saved.getApprovalType());
        return approvalRequestMapper.toDto(saved);
    }

    @Transactional(readOnly = true)
    public ApprovalRequestDto getById(Long id) {
        readScope();
        ApprovalRequest entity = approvalRequestRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", id));
        requireSameTenant(entity);
        return approvalRequestMapper.toDto(entity);
    }

    @Transactional(readOnly = true)
    public List<ApprovalRequestDto> getByQuoteId(String quoteId) {
        ApprovalPrincipal.Scope scope = readScope();
        List<ApprovalRequest> rows = scope.enforced()
                ? approvalRequestRepository.findScopedByQuoteId(quoteId, scope.tenantId(), scope.accountId())
                : approvalRequestRepository.findByQuoteIdAndDeletedFalseOrderBySubmittedAtDescIdDesc(quoteId);
        return approvalRequestMapper.toDtoList(rows);
    }

    @Transactional(readOnly = true)
    public List<ApprovalRequestDto> getPendingApprovals() {
        ApprovalPrincipal.Scope scope = readScope();
        List<ApprovalRequest> rows = scope.enforced()
                ? approvalRequestRepository.findScopedByStatus(ApprovalStatus.PENDING, scope.tenantId(), scope.accountId())
                : approvalRequestRepository.findByStatus(ApprovalStatus.PENDING);
        return pendingDtos(rows);
    }

    @Transactional(readOnly = true)
    public List<ApprovalRequestDto> getPendingApprovalsByTier(String tier) {
        ApprovalPrincipal.Scope scope = readScope();
        List<ApprovalRequest> rows = scope.enforced()
                ? approvalRequestRepository.findScopedByTierAndStatus(tier, ApprovalStatus.PENDING, scope.tenantId(), scope.accountId())
                : approvalRequestRepository.findByApprovalTierAndStatus(tier, ApprovalStatus.PENDING);
        return pendingDtos(rows);
    }

    public ApprovalRequestDto approve(Long id) {
        return approve(id, null);
    }

    public ApprovalRequestDto approve(Long id, String comment) {
        return approve(id, comment, null);
    }

    public ApprovalRequestDto approve(Long id, String comment, Long quoteVersion) {
        log.debug("Approving request ID: {}", id);

        ApprovalRequest request = findEntityById(id);
        String approver = authorizeDecision(request);
        requireNotSuperseded(request);
        List<ApprovalRequest> route = requireActionable(request);
        request.approve(approver);
        request.setDecisionComment(blankToNull(comment));

        ApprovalRequest saved = approvalRequestRepository.save(request);
        startNextStepClock(saved, route);
        ApprovalGrantedEvent granted = new ApprovalGrantedEvent(
                saved.getId(),
                saved.getQuoteId(),
                saved.getApproverId(),
                saved.getApprovalTier(),
                saved.getDecisionComment(),
                saved.getApprovedAt());
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.APPROVAL_GRANTED_V1,
                granted);
        historyRecorder.recordGranted(granted, quoteVersion);

        log.info("Approved request ID: {} for quote: {} by {}", id, request.getQuoteId(), request.getApproverId());

        return approvalRequestMapper.toDto(saved);
    }

    public ApprovalRequestDto reject(Long id, String rejectionReason) {
        return reject(id, rejectionReason, null);
    }

    public ApprovalRequestDto reject(Long id, String rejectionReason, Long quoteVersion) {
        log.debug("Rejecting request ID: {}", id);

        ApprovalRequest request = findEntityById(id);
        String approver = authorizeDecision(request);
        requireNotSuperseded(request);
        List<ApprovalRequest> route = requireActionable(request);
        request.reject(approver, rejectionReason);
        request.setDecisionComment(blankToNull(rejectionReason));

        ApprovalRequest saved = approvalRequestRepository.save(request);
        cancelOpenSiblings(saved, route);

        ApprovalRejectedEvent event = new ApprovalRejectedEvent(
                request.getQuoteId(),
                request.getRejectedAt(),
                rejectionReason,
                "REVISE_QUOTE"
        );

        outboxEventPublisher.publish(
                "ApprovalRequest",
                request.getQuoteId(),
                EventContractRegistry.QUOTE_APPROVAL_REJECTED_V1,
                event
        );
        ApprovalRejected rejected = new ApprovalRejected(
                saved.getId(),
                saved.getQuoteId(),
                saved.getApproverId(),
                saved.getApprovalTier(),
                saved.getDecisionComment(),
                saved.getRejectedAt());
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.APPROVAL_REJECTED_V1,
                rejected);
        historyRecorder.recordRejected(rejected, quoteVersion);

        log.info("Rejected request ID: {} for quote: {} by {}", id, request.getQuoteId(), request.getApproverId());

        return approvalRequestMapper.toDto(saved);
    }

    /**
     * Person-triggered escalation. The SLA window must already have elapsed, and the caller must be
     * allowed to decide the current tier. The requester may escalate; this is not a grant or a rejection.
     */
    public ApprovalRequestDto escalate(Long id) {
        return escalate(id, null);
    }

    public ApprovalRequestDto escalate(Long id, Long quoteVersion) {
        ApprovalRequest request = findEntityById(id);
        authorize(request, false);
        requireNotSuperseded(request);
        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new BusinessException("Only a PENDING approval can be escalated",
                    HttpStatus.CONFLICT, "APPROVAL_NOT_PENDING");
        }
        requireActionable(request);
        Instant now = clock.instant();
        if (request.getSlaDeadline() == null || now.isBefore(request.getSlaDeadline())) {
            throw new BusinessException("SLA window has not elapsed",
                    HttpStatus.CONFLICT, "SLA_WINDOW_OPEN");
        }
        if (!advance(request, now, false, quoteVersion)) {
            throw new BusinessException("Escalation path has no further tier",
                    HttpStatus.CONFLICT, "NO_ESCALATION_PATH");
        }
        return approvalRequestMapper.toDto(request);
    }

    /**
     * System sweep. Advances every pending request whose deadline is at or before the clock.
     * A request already at the end of its path drops its deadline so the sweep does not retry it.
     */
    public int escalateDue() {
        Instant now = clock.instant();
        int advanced = 0;
        for (ApprovalRequest request : approvalRequestRepository
                .findByStatusAndDeletedFalseAndSlaDeadlineLessThanEqual(ApprovalStatus.PENDING, now)) {
            if (isAmendment(request)) {
                continue;
            }
            if (advance(request, now, true, null)) {
                advanced++;
            }
        }
        return advanced;
    }

    private boolean advance(ApprovalRequest request, Instant now, boolean clearWhenExhausted, Long quoteVersion) {
        if (request.getStatus() != ApprovalStatus.PENDING) {
            return false;
        }
        Optional<String> next = EscalationPath.next(request.getApprovalTier(), request.getEscalationPath());
        if (next.isEmpty()) {
            if (clearWhenExhausted && request.getSlaDeadline() != null) {
                request.setSlaDeadline(null);
                approvalRequestRepository.save(request);
            }
            return false;
        }
        String fromTier = request.getApprovalTier();
        request.setEscalatedFromTier(fromTier);
        request.setApprovalTier(next.get());
        request.setEscalatedAt(now);
        request.setSlaDeadline(now.plus(slaWindow));
        ApprovalRequest saved = approvalRequestRepository.save(request);
        ApprovalEscalatedEvent escalated = new ApprovalEscalatedEvent(
                saved.getId(),
                saved.getQuoteId(),
                fromTier,
                next.get(),
                now,
                saved.getSlaDeadline());
        outboxEventPublisher.publish(
                "ApprovalRequest",
                saved.getQuoteId(),
                EventContractRegistry.APPROVAL_ESCALATED_V1,
                escalated);
        historyRecorder.recordEscalated(escalated, quoteVersion);
        log.info("Escalated approval {} from {} to {}", saved.getId(), fromTier, next.get());
        return true;
    }

    /**
     * Who decides, after checking they may (ADR-016 decision 7). Refusals are 401 without a verified caller; then
     * 404 for another tenant's row, exactly like a missing id (H4), before any other check so the answer cannot
     * reveal that the id exists; then 403 for a service, a role that does not satisfy the tier, or the requester
     * deciding their own request.
     */
    private String authorizeDecision(ApprovalRequest request) {
        return authorize(request, true);
    }

    /**
     * @param forbidSelf grant and rejection refuse the requester. Escalation does not: moving a stalled
     *                   request is not deciding it.
     */
    private String authorize(ApprovalRequest request, boolean forbidSelf) {
        Optional<Caller> caller = currentActor.caller();
        if (caller.isEmpty()) {
            if (!currentActor.unverifiedCallersAllowed()) {
                throw new BusinessException("An authenticated user is required to decide approvals",
                        HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
            }
            log.warn("dev mode: approval {} decided without a verified user, recorded as {}",
                    request.getId(), currentActor.self());
            return currentActor.self();
        }
        requireSameTenant(request);
        if (!(caller.get() instanceof Caller.User user)) {
            throw new BusinessException("Approvals are decided by people, not by services",
                    HttpStatus.FORBIDDEN, "APPROVER_MUST_BE_A_USER");
        }
        if (!ApprovalAuthority.mayDecide(user.authorities(), request.getApprovalTier())) {
            log.warn("Refused decision on approval {} (tier {}) by {}: none of {}", request.getId(),
                    request.getApprovalTier(), user.actorId(), ApprovalAuthority.decidersOf(request.getApprovalTier()));
            throw new BusinessException("Deciding a " + request.getApprovalTier() + " approval needs one of the roles "
                    + new TreeSet<>(ApprovalAuthority.decidersOf(request.getApprovalTier())),
                    HttpStatus.FORBIDDEN, "APPROVER_ROLE_REQUIRED");
        }
        if (forbidSelf && user.actorId().equalsIgnoreCase(request.getRequesterId())) {
            log.warn("Refused self-approval of approval {} by its requester {}", request.getId(), user.actorId());
            throw new BusinessException("The requester cannot decide their own approval",
                    HttpStatus.FORBIDDEN, "SELF_APPROVAL");
        }
        return user.actorId();
    }

    /**
     * Refuses a decision on a matrix row whose turn has not come, or whose route was rejected. Returns the locked route
     * rows, empty for a row that is not part of a route. A row already decided is left to the state machine.
     */
    private List<ApprovalRequest> requireActionable(ApprovalRequest request) {
        if (!MatrixRoute.routed(request) || request.getStatus() != ApprovalStatus.PENDING) {
            return List.of();
        }
        approvalRequestRepository.lockRoute(request.getQuoteId(), request.getQuoteVersion());
        List<ApprovalRequest> route = MatrixRoute.rows(approvalRequestRepository, request);
        if (MatrixRoute.rejected(request, route)) {
            throw new BusinessException("Approval " + request.getId() + " belongs to a rejected route",
                    HttpStatus.CONFLICT, "APPROVAL_ROUTE_REJECTED");
        }
        if (MatrixRoute.waiting(request, route)) {
            throw new BusinessException("Approval " + request.getId() + " waits for an earlier step",
                    HttpStatus.CONFLICT, "APPROVAL_STEP_WAITING");
        }
        return route;
    }

    /** The SLA window of a later step opens when its last earlier row is approved. */
    private void startNextStepClock(ApprovalRequest approved, List<ApprovalRequest> route) {
        for (ApprovalRequest next : route) {
            if (next.getStatus() == ApprovalStatus.PENDING && next.getSlaDeadline() == null
                    && next.getRoutingStep() > approved.getRoutingStep() && !MatrixRoute.waiting(next, route)) {
                next.setSlaDeadline(clock.instant().plus(slaWindow));
                approvalRequestRepository.save(next);
            }
        }
    }

    private void cancelOpenSiblings(ApprovalRequest rejected, List<ApprovalRequest> route) {
        for (ApprovalRequest sibling : route) {
            if (sibling.getStatus() == ApprovalStatus.PENDING && !sibling.getId().equals(rejected.getId())) {
                sibling.cancel();
                approvalRequestRepository.save(sibling);
                log.info("Cancelled approval {}: approval {} rejected quote {}", sibling.getId(), rejected.getId(),
                        rejected.getQuoteId());
            }
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * H4 owns this check. Decisions (and DRG-444 escalate) must call it BEFORE the role, self-approval and
     * people-only checks, so a caller without the role cannot tell another tenant's id from a missing one
     * (a 403 there would be an existence oracle). A different tenant, a row with
     * no tenant (so an unbackfilled row is not shared), and a different account when the caller is
     * account-scoped all answer 404, exactly like a missing id, so a caller cannot learn which ids exist in
     * another tenant (user decision, 2026-11-24). Dev mode returns before this method.
     */
    void requireSameTenant(ApprovalRequest request) {
        ApprovalTenancy.requireSameTenant(request);
    }

    /**
     * A superseded request was replaced by a newer one for the same quote line, carrying different figures (owner
     * decision 9), so a decision on it would approve or reject figures nobody is asking about any more. Checked after
     * {@link #authorizeDecision}, so a caller who may not decide learns nothing about the request's state.
     */
    private static void requireNotSuperseded(ApprovalRequest request) {
        if (request.getStatus() == ApprovalStatus.SUPERSEDED) {
            throw new BusinessException("Approval " + request.getId() + " was superseded by approval "
                    + request.getSupersededBy() + " and can no longer be decided; decide the newer request",
                    HttpStatus.CONFLICT, "APPROVAL_SUPERSEDED");
        }
    }

    /**
     * Writes require a tenant from the verified token. Dev mode, with no token, may still record a null tenant.
     * A token without {@code tid} is refused. The request body is not a source.
     */
    private ApprovalPrincipal.Scope writeScope() {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant() || (!scope.enforced() && !currentActor.unverifiedCallersAllowed())) {
            throw tenantRequired();
        }
        return scope;
    }

    /**
     * Reads outside dev mode require a tenant. A different tenant, or a different account when the caller
     * is account-scoped, is not found. Dev mode with no token keeps the unscoped queries.
     */
    private ApprovalPrincipal.Scope readScope() {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant() || (!scope.enforced() && !currentActor.unverifiedCallersAllowed())) {
            throw tenantRequired();
        }
        return scope;
    }

    private ApprovalRequest findEntityById(Long id) {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant()) {
            throw tenantRequired();
        }
        ApprovalRequest request = approvalRequestRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", id));
        if (isAmendment(request)) {
            throw new ResourceNotFoundException("ApprovalRequest", id);
        }
        return request;
    }

    /**
     * Decision-service inbox: skip amendment rows and matrix steps that are not yet someone's turn
     * ({@link MatrixRoute#actionable}). Unrouted rows stay listed.
     */
    private List<ApprovalRequestDto> pendingDtos(List<ApprovalRequest> rows) {
        return approvalRequestMapper.toDtoList(
                MatrixRoute.actionable(approvalRequestRepository, withoutAmendments(rows)));
    }

    private static List<ApprovalRequest> withoutAmendments(List<ApprovalRequest> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream().filter(row -> !isAmendment(row)).toList();
    }

    private static boolean isAmendment(ApprovalRequest request) {
        return request != null && request.getApprovalType() == ApprovalType.CONTRACT_MODIFICATION;
    }

    /**
     * DRG-980: submits come from a service identity, never a person. The requester recorded is the person the
     * service names (their {@code oid}); a service actor id is not a person. Dev mode, with no caller and no named
     * person, records this service.
     */
    private String requireActingUser(String actingUserId) {
        Optional<Caller> caller = currentActor.caller();
        if (caller.isEmpty() && !currentActor.unverifiedCallersAllowed()) {
            throw new BusinessException("An authenticated service is required to submit approvals",
                    HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        if (caller.isPresent() && !(caller.get() instanceof Caller.Service)) {
            throw new BusinessException("Approvals are submitted by the quote service, not directly",
                    HttpStatus.FORBIDDEN, "SERVICE_CALLER_REQUIRED");
        }
        if (actingUserId == null || actingUserId.isBlank()) {
            if (caller.isEmpty()) {
                return currentActor.self();
            }
            throw new BusinessException("actingUserId is required", HttpStatus.BAD_REQUEST, "ACTING_USER_REQUIRED");
        }
        String person = ActingUser.require(actingUserId);
        log.info("Approval submit by {} on behalf of {}", caller.map(c -> c.actorId()).orElse("dev"), person);
        return person;
    }

    private static BusinessException tenantRequired() {
        return new BusinessException("Tenant is not on the verified token",
                HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
    }
}
