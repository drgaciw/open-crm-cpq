package com.opencrm.approval.amendment;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.AmendmentApprovalView;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.EvaluateAndSubmitResponse;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingRequest;
import com.opencrm.approval.amendment.AmendmentApprovalDtos.SupersedePendingResponse;
import com.opencrm.approval.domain.ApprovalRequest;
import com.opencrm.approval.domain.ApprovalStatus;
import com.opencrm.approval.domain.ApprovalType;
import com.opencrm.approval.repository.ApprovalRequestRepository;
import com.opencrm.approval.service.ActingUser;
import com.opencrm.approval.service.ApprovalAuthority;
import com.opencrm.approval.service.ApprovalDecisionEventPublisher;
import com.opencrm.approval.service.ApprovalHistoryRecorder;
import com.opencrm.approval.service.ApprovalPrincipal;
import com.opencrm.audit.AuditTrailService;
import com.opencrm.audit.dto.AppendAuditEntryCommand;
import com.opencrm.common.event.dto.ApprovalGrantedEvent;
import com.opencrm.common.event.dto.ApprovalRejected;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.CurrentActor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * DRG-560 commercial amendment approvals and revision supersession service.
 *
 * <p>Reuses the existing {@code approval_requests} table with {@link ApprovalType#CONTRACT_MODIFICATION}
 * and {@code line_id = null} (OQ-560-1 / OQ-560-5). Fires strictly on OQ17 triggers ({@code OVERRIDE},
 * {@code BACKDATING}, {@code ARR_DELTA_ABOVE_THRESHOLD}). Those inputs are computed from the
 * persisted quote and policy. The request's trigger flags and threshold are ignored. The requester
 * is an Entra object id ({@link ActingUser}). Self-approval and self-rejection are HTTP 403
 * {@code SELF_APPROVAL_FORBIDDEN}. Supersession touches only {@code PENDING} rows (OQ-560-6).</p>
 */
@Service
@Transactional
public class AmendmentApprovalService {

    public static final String FINANCE_THRESHOLD_REQUIRED = "FINANCE_THRESHOLD_REQUIRED";
    public static final String SELF_APPROVAL_FORBIDDEN = "SELF_APPROVAL_FORBIDDEN";
    public static final String INSUFFICIENT_APPROVAL_TIER = "INSUFFICIENT_APPROVAL_TIER";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String INVALID_AMENDMENT_APPROVAL_REQUEST = "INVALID_AMENDMENT_APPROVAL_REQUEST";
    public static final Pattern QUOTE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");

    public static final String BREACH_OVERRIDE = "OVERRIDE";
    public static final String BREACH_BACKDATING = "BACKDATING";
    public static final String BREACH_ARR_DELTA = "ARR_DELTA_ABOVE_THRESHOLD";
    public static final String BREACH_ARR_UNKNOWN = "ARR_DELTA_UNKNOWN";
    public static final String AMENDMENT_FACTS_INCOMPLETE = "AMENDMENT_FACTS_INCOMPLETE";

    public static final String TIER_DEAL_DESK = "DEAL_DESK";
    public static final String TIER_SALES_VP = "SALES_VP";

    public static final String AUDIT_AGGREGATE_TYPE = "AMENDMENT_APPROVAL";
    public static final String AUDIT_ACTION_APPROVED = "AMENDMENT_APPROVAL_APPROVED";
    public static final String AUDIT_ACTION_REJECTED = "AMENDMENT_APPROVAL_REJECTED";

    private final ApprovalRequestRepository repository;
    private final CurrentActor currentActor;
    private final AmendmentQuoteFactsSource quoteFacts;
    private final AuditTrailService auditTrailService;
    private final ObjectMapper objectMapper;
    private final ApprovalDecisionEventPublisher decisionEventPublisher;
    private final ApprovalHistoryRecorder historyRecorder;
    private Clock clock = Clock.systemUTC();

    public AmendmentApprovalService(
            ApprovalRequestRepository repository,
            CurrentActor currentActor,
            AmendmentQuoteFactsSource quoteFacts) {
        this(repository, currentActor, quoteFacts, (AuditTrailService) null, new ObjectMapper(), null, null);
    }

    public AmendmentApprovalService(
            ApprovalRequestRepository repository,
            CurrentActor currentActor,
            AmendmentQuoteFactsSource quoteFacts,
            AuditTrailService auditTrailService,
            ObjectMapper objectMapper) {
        this(repository, currentActor, quoteFacts, auditTrailService, objectMapper, null, null);
    }

    public AmendmentApprovalService(
            ApprovalRequestRepository repository,
            CurrentActor currentActor,
            AmendmentQuoteFactsSource quoteFacts,
            AuditTrailService auditTrailService,
            ObjectMapper objectMapper,
            ApprovalDecisionEventPublisher decisionEventPublisher,
            ApprovalHistoryRecorder historyRecorder) {
        this.repository = repository;
        this.currentActor = currentActor;
        this.quoteFacts = quoteFacts;
        this.auditTrailService = auditTrailService;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.decisionEventPublisher = decisionEventPublisher;
        this.historyRecorder = historyRecorder == null ? ApprovalHistoryRecorder.noop() : historyRecorder;
    }

    /**
     * Spring wiring. DRG-1000 (DRG-560 F-4): the decision outbox publisher and the approval history recorder are
     * required, so the application cannot start in a shape where an amendment approve or reject commits without
     * its outbox event and history row (fail closed). The plain constructors above stay for unit tests.
     */
    @Autowired
    public AmendmentApprovalService(
            ApprovalRequestRepository repository,
            CurrentActor currentActor,
            AmendmentQuoteFactsSource quoteFacts,
            ObjectProvider<AuditTrailService> auditTrailServiceProvider,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            ApprovalDecisionEventPublisher decisionEventPublisher,
            ApprovalHistoryRecorder historyRecorder) {
        this(repository,
                currentActor,
                quoteFacts,
                auditTrailServiceProvider == null ? null : auditTrailServiceProvider.getIfAvailable(),
                objectMapperProvider == null ? new ObjectMapper() : objectMapperProvider.getIfAvailable(ObjectMapper::new),
                Objects.requireNonNull(decisionEventPublisher, "decisionEventPublisher"),
                Objects.requireNonNull(historyRecorder, "historyRecorder"));
    }

    public static String requireValidQuoteId(String quoteId) {
        if (quoteId == null || !QUOTE_ID_PATTERN.matcher(quoteId).matches()) {
            throw new BusinessException("quoteId must match ^[A-Za-z0-9_-]{1,64}$",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        return quoteId;
    }

    void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public EvaluateAndSubmitResponse evaluateAndSubmit(EvaluateAndSubmitRequest request) {
        if (request == null) {
            throw new BusinessException("quoteId is required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        String quoteId = requireValidQuoteId(request.quoteId());
        String actingUser = requireHumanRequester(request.actingUserId());
        String tenantId = resolveSubmitTenant(request.quoteTenantId(), quoteId);
        AmendmentQuoteFacts facts = quoteInTenant(quoteId, tenantId);

        List<String> breaches = evaluateOq17Triggers(facts);
        if (breaches.isEmpty()) {
            return new EvaluateAndSubmitResponse(false, null, null, null, null, List.of(), 0);
        }

        // Highest tier governs: OVERRIDE -> SALES_VP; BACKDATING / ARR_DELTA_ABOVE_THRESHOLD -> DEAL_DESK.
        String tier = breaches.contains(BREACH_OVERRIDE) ? TIER_SALES_VP : TIER_DEAL_DESK;
        Instant now = clock.instant();
        String reason = isBlank(request.reason())
                ? "Amendment commercial approval required (" + String.join(", ", breaches) + ")"
                : request.reason().trim();

        ApprovalRequest entity = ApprovalRequest.builder()
                .quoteId(quoteId)
                .tenantId(tenantId)
                .accountId(blankToNull(facts.accountId()))
                .lineId(null)
                .approvalType(ApprovalType.CONTRACT_MODIFICATION)
                .status(ApprovalStatus.PENDING)
                .approvalTier(tier)
                .breachTypes(String.join(",", breaches))
                .quoteVersion(firstNonBlank(facts.quoteVersion(), request.quoteVersion()))
                .currencyCode(firstNonBlank(facts.currency(), request.currencyCode()))
                .requesterId(actingUser)
                .reason(reason)
                .submittedAt(now)
                .build();

        ApprovalRequest saved = repository.saveAndFlush(entity);

        // Supersede any earlier open PENDING CONTRACT_MODIFICATION rows for this (tenantId, quoteId).
        List<ApprovalRequest> existing = repository.findScopedByQuoteId(quoteId, tenantId, null);
        int supersededCount = 0;
        for (ApprovalRequest prior : existing) {
            if (prior.getApprovalType() == ApprovalType.CONTRACT_MODIFICATION
                    && prior.getStatus() == ApprovalStatus.PENDING
                    && !saved.getId().equals(prior.getId())) {
                prior.supersede(saved.getId());
                prior.setDecisionComment("Superseded by newer amendment approval APR-" + saved.getId());
                repository.save(prior);
                supersededCount++;
            }
        }

        return new EvaluateAndSubmitResponse(
                true,
                approvalRefOf(saved.getId()),
                saved.getId(),
                saved.getApprovalTier(),
                saved.getStatus(),
                List.copyOf(breaches),
                supersededCount);
    }

    public SupersedePendingResponse supersedePendingOnRevision(SupersedePendingRequest request) {
        if (request == null) {
            throw new BusinessException("quoteId and newRevisionRef are required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        String quoteId = requireValidQuoteId(request.quoteId());
        if (isBlank(request.newRevisionRef())) {
            throw new BusinessException("quoteId and newRevisionRef are required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        String tenantId = resolveSubmitTenant(request.quoteTenantId(), quoteId);
        return supersedePendingOnRevision(tenantId, quoteId, request.newRevisionRef().trim());
    }

    /**
     * Transitions all open {@code PENDING} {@link ApprovalType#CONTRACT_MODIFICATION} rows for
     * {@code (tenantId, quoteId)} to {@link ApprovalStatus#SUPERSEDED} while leaving {@code APPROVED}
     * and other terminal rows untouched (OQ-560-6).
     */
    public SupersedePendingResponse supersedePendingOnRevision(
            String tenantId, String quoteId, String newRevisionRef) {
        String validQuote = requireValidQuoteId(quoteId);
        if (isBlank(tenantId) || isBlank(newRevisionRef)) {
            throw new BusinessException("tenantId, quoteId, and newRevisionRef are required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        String trimmedTenant = tenantId.trim();
        String trimmedRev = newRevisionRef.trim();

        List<ApprovalRequest> rows = repository.findScopedByQuoteId(validQuote, trimmedTenant, null);
        List<Long> supersededIds = new ArrayList<>();
        for (ApprovalRequest row : rows) {
            if (row.getApprovalType() == ApprovalType.CONTRACT_MODIFICATION
                    && row.getStatus() == ApprovalStatus.PENDING) {
                // V1_8 chk_approval_superseded requires non-null superseded_by referencing approval_requests(id)
                // and superseded_at when status = SUPERSEDED. For standalone revision invalidation (no replacement
                // row yet), reference the row's own persisted id and record the revision marker in decisionComment.
                row.supersede(row.getId());
                row.setDecisionComment("Superseded on revision: " + trimmedRev);
                repository.save(row);
                supersededIds.add(row.getId());
            }
        }
        return new SupersedePendingResponse(validQuote, trimmedRev, supersededIds.size(), List.copyOf(supersededIds));
    }

    @Transactional(readOnly = true)
    public List<AmendmentApprovalView> listByQuoteId(String quoteId) {
        String validQuote = requireValidQuoteId(quoteId);
        ApprovalPrincipal.Scope scope = requireReadScope();
        List<ApprovalRequest> rows = scope.enforced()
                ? repository.findScopedByQuoteId(validQuote, scope.tenantId(), scope.accountId())
                : repository.findByQuoteIdAndDeletedFalseOrderBySubmittedAtDescIdDesc(validQuote);
        return rows.stream()
                .filter(row -> row.getApprovalType() == ApprovalType.CONTRACT_MODIFICATION)
                .map(AmendmentApprovalService::toView)
                .toList();
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public AmendmentApprovalView approve(Long id, String comment) {
        return approve(id, comment, null);
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public AmendmentApprovalView approve(Long id, String comment, String actingUserId) {
        ApprovalRequest entity = loadScopedAmendmentApproval(id);
        String deciderId = authorizeDecision(entity, actingUserId);
        if (entity.getStatus() != ApprovalStatus.PENDING) {
            throw new IllegalStateException("Can only approve PENDING amendment approval requests");
        }
        String normalizedComment = blankToNull(comment);
        entity.approve(deciderId);
        entity.setDecisionComment(normalizedComment);
        ApprovalRequest saved = repository.save(entity);
        ApprovalGrantedEvent granted = decisionEventPublisher != null
                ? decisionEventPublisher.emitGranted(saved)
                : ApprovalDecisionEventPublisher.grantedEvent(saved);
        historyRecorder.recordGranted(granted, parseQuoteVersion(saved.getQuoteVersion()));
        recordDecisionAudit(saved, AUDIT_ACTION_APPROVED, deciderId, normalizedComment, null);
        return toView(saved);
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public AmendmentApprovalView reject(Long id, String rejectionReason, String comment) {
        return reject(id, rejectionReason, comment, null);
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public AmendmentApprovalView reject(Long id, String rejectionReason, String comment, String actingUserId) {
        if (isBlank(rejectionReason)) {
            throw new BusinessException("rejectionReason is required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        ApprovalRequest entity = loadScopedAmendmentApproval(id);
        String deciderId = authorizeDecision(entity, actingUserId);
        if (entity.getStatus() != ApprovalStatus.PENDING) {
            throw new IllegalStateException("Can only reject PENDING amendment approval requests");
        }
        String trimmedReason = rejectionReason.trim();
        String normalizedComment = isBlank(comment) ? trimmedReason : comment.trim();
        entity.reject(deciderId, trimmedReason);
        entity.setDecisionComment(normalizedComment);
        ApprovalRequest saved = repository.save(entity);
        ApprovalRejected rejected = decisionEventPublisher != null
                ? decisionEventPublisher.emitRejected(saved, trimmedReason)
                : ApprovalDecisionEventPublisher.rejectedEvent(saved);
        historyRecorder.recordRejected(rejected, parseQuoteVersion(saved.getQuoteVersion()));
        recordDecisionAudit(saved, AUDIT_ACTION_REJECTED, deciderId, normalizedComment, trimmedReason);
        return toView(saved);
    }

    private void recordDecisionAudit(
            ApprovalRequest saved,
            String action,
            String deciderId,
            String comment,
            String rejectionReason) {
        if (auditTrailService == null) {
            return;
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("quoteId", saved.getQuoteId());
        metadata.put("approvalTier", saved.getApprovalTier());
        metadata.put("deciderId", deciderId);
        metadata.put("serviceClientId", resolveServiceClientId());
        if (comment != null) {
            metadata.put("comment", comment);
        }
        if (rejectionReason != null) {
            metadata.put("rejectionReason", rejectionReason);
        }
        String details;
        try {
            details = objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize amendment approval audit details", ex);
        }
        auditTrailService.append(new AppendAuditEntryCommand(
                saved.getTenantId(),
                AUDIT_AGGREGATE_TYPE,
                String.valueOf(saved.getId()),
                deciderId,
                action,
                details,
                clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    private String resolveServiceClientId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token && token.isAuthenticated()) {
            Jwt jwt = token.getToken();
            String azp = jwt.getClaimAsString("azp");
            if (!isBlank(azp)) {
                return azp.trim();
            }
            String appid = jwt.getClaimAsString("appid");
            if (!isBlank(appid)) {
                return appid.trim();
            }
        }
        return currentActor.caller()
                .filter(Caller.Service.class::isInstance)
                .map(Caller::actorId)
                .orElse(null);
    }

    private AmendmentQuoteFacts quoteInTenant(String quoteId, String tenantId) {
        AmendmentQuoteFacts facts = quoteFacts.find(quoteId).orElse(null);
        if (facts == null) {
            throw new ResourceNotFoundException("Quote", quoteId);
        }
        // The quote GET is tenant-scoped by the relayed token, so a cross-tenant quote is already a 404
        // and never arrives here. When the payload does name a tenant, it must be this token's tenant.
        if (!isBlank(facts.tenantId()) && !tenantId.equals(facts.tenantId().trim())) {
            throw new ResourceNotFoundException("Quote", quoteId);
        }
        return facts;
    }

    /**
     * Submit is a service call. The person is {@code actingUserId}, validated as an Entra object id.
     * Dev mode, with no caller, may still name that person. A user token may not submit.
     */
    private String requireHumanRequester(String actingUserId) {
        Optional<Caller> caller = currentActor.caller();
        if (caller.isEmpty() && !currentActor.unverifiedCallersAllowed()) {
            throw new BusinessException("An authenticated service is required to submit amendment approvals",
                    HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED");
        }
        if (caller.isPresent() && !(caller.get() instanceof Caller.Service)) {
            throw new BusinessException("Amendment approvals are submitted by a service, not directly",
                    HttpStatus.FORBIDDEN, "SERVICE_CALLER_REQUIRED");
        }
        return ActingUser.require(actingUserId);
    }

    /** Trigger flags, the ARR delta and the finance threshold on the request are not read. */
    private List<String> evaluateOq17Triggers(AmendmentQuoteFacts facts) {
        List<String> breaches = new ArrayList<>();
        if (facts.overrideTriggered()) {
            breaches.add(BREACH_OVERRIDE);
        }
        if (facts.backdatingTriggered()) {
            breaches.add(BREACH_BACKDATING);
        }
        if (facts.arrDeltaUnknown()) {
            breaches.add(BREACH_ARR_UNKNOWN);
        } else if (facts.arrDelta() != null) {
            BigDecimal threshold = facts.financeThresholdAmount();
            if (threshold == null || threshold.signum() < 0) {
                throw new BusinessException(
                        "A non-negative finance ARR threshold on the commercial policy is required to evaluate ARR delta",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        FINANCE_THRESHOLD_REQUIRED);
            }
            if (facts.arrDelta().abs().compareTo(threshold) > 0) {
                breaches.add(BREACH_ARR_DELTA);
            }
        }
        return breaches;
    }

    private ApprovalRequest loadScopedAmendmentApproval(Long id) {
        ApprovalPrincipal.Scope scope = requireReadScope();
        ApprovalRequest entity = scope.enforced()
                ? repository.findScopedById(id, scope.tenantId(), scope.accountId())
                        .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", id))
                : repository.findById(id)
                        .orElseThrow(() -> new ResourceNotFoundException("ApprovalRequest", id));
        if (entity.getApprovalType() != ApprovalType.CONTRACT_MODIFICATION) {
            throw new ResourceNotFoundException("ApprovalRequest", id);
        }
        return entity;
    }

    private String authorizeDecision(ApprovalRequest entity, String actingUserId) {
        Caller caller = currentActor.caller().orElse(null);
        if (caller instanceof Caller.Service) {
            String deciderId = ActingUser.require(actingUserId);
            forbidSelfDecision(entity, deciderId);
            return deciderId;
        }
        if (caller != null) {
            if (!(caller instanceof Caller.User user)) {
                throw new BusinessException("Only a verified human approver may decide an amendment approval",
                        HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
            }
            Set<String> authorities = user.authorities().isEmpty() ? currentAuthorities() : user.authorities();
            if (!ApprovalAuthority.mayDecide(authorities, entity.getApprovalTier())) {
                throw new BusinessException(
                        "Caller lacks authority to decide tier " + entity.getApprovalTier(),
                        HttpStatus.FORBIDDEN,
                        INSUFFICIENT_APPROVAL_TIER);
            }
            String deciderId = user.actorId();
            forbidSelfDecision(entity, deciderId);
            return deciderId;
        }
        // Dev-mode fallback (no verified JWT on thread): allowed only when dev mode permits unverified callers.
        if (!currentActor.unverifiedCallersAllowed()) {
            throw new BusinessException("Only a verified human approver may decide an amendment approval",
                    HttpStatus.FORBIDDEN, ACTOR_REQUIRED);
        }
        String fallbackActor = currentActor.id();
        forbidSelfDecision(entity, fallbackActor);
        return fallbackActor;
    }

    private static void forbidSelfDecision(ApprovalRequest entity, String deciderId) {
        if (entity.getRequesterId() != null && entity.getRequesterId().equalsIgnoreCase(deciderId)) {
            throw new BusinessException(
                    "Self-decision is forbidden: requester cannot approve or reject their own amendment",
                    HttpStatus.FORBIDDEN,
                    SELF_APPROVAL_FORBIDDEN);
        }
    }

    private String resolveSubmitTenant(String quoteTenantId, String quoteId) {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant()) {
            throw new BusinessException("Tenant claim tid is required on verified token",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        if (scope.enforced()) {
            if (isBlank(quoteTenantId) || !scope.tenantId().equals(quoteTenantId.trim())) {
                throw new ResourceNotFoundException("Quote", quoteId);
            }
            return scope.tenantId();
        }
        if (isBlank(quoteTenantId)) {
            throw new BusinessException("quoteTenantId is required",
                    HttpStatus.BAD_REQUEST, INVALID_AMENDMENT_APPROVAL_REQUEST);
        }
        return quoteTenantId.trim();
    }

    private static ApprovalPrincipal.Scope requireReadScope() {
        ApprovalPrincipal.Scope scope = ApprovalPrincipal.current();
        if (scope.jwtWithoutTenant()) {
            throw new BusinessException("Tenant claim tid is required on verified token",
                    HttpStatus.FORBIDDEN, TENANT_REQUIRED);
        }
        return scope;
    }

    private static Set<String> currentAuthorities() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return Set.of();
        }
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
    }

    static AmendmentApprovalView toView(ApprovalRequest entity) {
        return new AmendmentApprovalView(
                entity.getId(),
                entity.getId() == null ? null : approvalRefOf(entity.getId()),
                entity.getQuoteId(),
                entity.getTenantId(),
                entity.getLineId(),
                entity.getApprovalType(),
                entity.getStatus(),
                entity.getApprovalTier(),
                entity.getBreachTypes(),
                entity.getQuoteVersion(),
                entity.getCurrencyCode(),
                entity.getRequesterId(),
                entity.getApproverId(),
                entity.getReason(),
                entity.getDecisionComment(),
                entity.getRejectionReason(),
                entity.getSupersededBy(),
                entity.getSubmittedAt(),
                entity.getApprovedAt(),
                entity.getRejectedAt(),
                entity.getSupersededAt());
    }

    static List<String> parseBreaches(String breachTypes) {
        if (isBlank(breachTypes)) {
            return List.of();
        }
        return Arrays.stream(breachTypes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static String approvalRefOf(Long id) {
        return "APR-" + id;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static String firstNonBlank(String preferred, String fallback) {
        if (!isBlank(preferred)) {
            return preferred.trim();
        }
        return blankToNull(fallback);
    }

    private static Long parseQuoteVersion(String quoteVersion) {
        if (isBlank(quoteVersion)) {
            return null;
        }
        try {
            return Long.valueOf(quoteVersion.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
