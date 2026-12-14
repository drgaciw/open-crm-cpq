package com.opencrm.approval.inbox;

import com.opencrm.approval.inbox.DecisionInboxModels.AuthorizedCitationView;
import com.opencrm.approval.inbox.DecisionInboxModels.BusinessRuleResultView;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionCardStatus;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxAction;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionInboxActionResponse;
import com.opencrm.approval.inbox.DecisionInboxModels.DecisionReviewCardView;
import com.opencrm.approval.inbox.DecisionInboxModels.DismissalQualityReason;
import com.opencrm.approval.inbox.DecisionInboxModels.EvidenceCitation;
import com.opencrm.approval.inbox.DecisionInboxModels.ModelAdviceView;
import com.opencrm.approval.inbox.DecisionInboxModels.PublishDecisionCardRequest;
import com.opencrm.approval.inbox.DecisionInboxModels.RevisionDiffEntry;
import com.opencrm.approval.inbox.DecisionInboxModels.StaleRevisionConflictView;
import com.opencrm.approval.inbox.DecisionInboxModels.SubmitDecisionInboxActionRequest;
import com.opencrm.approval.inbox.DecisionInboxRepository.StoredCardRow;
import com.opencrm.approval.inbox.DecisionInboxRepository.StoredDispositionRow;
import com.opencrm.approval.inbox.DecisionInboxRepository.StoredTelemetryRow;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import com.opencrm.security.web.EntraRoleAuthorities;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-1074 (BC-04-08, Decision N6.1..N6.3) evidence-based decision inbox application service.
 *
 * <ul>
 *   <li><b>N6.1:</b> computes permitted actions from caller authority, rechecks role/tenant/revision server-side,
 *       refuses binding commercial actions (e.g. {@code APPROVE}) from the advisory inbox ({@code 403 AUTHORITY_FORBIDDEN}),
 *       and never creates an approval, commercial change, or external communication.</li>
 *   <li><b>N6.2:</b> invalidates stale cards when a newer subject revision arrives (returning {@code 409 STALE_CARD_REVISION}
 *       with exact {@code revisionDiff}), enforces idempotency and at-most-one action per revision, and records dismissal
 *       reasons into separate evaluation-quality telemetry.</li>
 *   <li><b>N6.3:</b> maps action-ID-only model advice to static approved labels (never inventing rationale text),
 *       omits restricted file citations for unauthorized viewers (zero metadata/URL leak), and never auto-invokes actions.</li>
 * </ul>
 */
@Service
public class DecisionInboxService {

    public static final String ERR_AUTHORITY_FORBIDDEN = "AUTHORITY_FORBIDDEN";
    public static final String ERR_STALE_CARD_REVISION = "STALE_CARD_REVISION";
    public static final String ERR_REVISION_ALREADY_ACTIONED = "REVISION_ALREADY_ACTIONED";
    public static final String ERR_CARD_EXPIRED = "CARD_EXPIRED";
    public static final String ERR_DISMISSAL_REASON_REQUIRED = "DISMISSAL_REASON_REQUIRED";
    public static final String ERR_IDEMPOTENCY_KEY_REQUIRED = "IDEMPOTENCY_KEY_REQUIRED";
    public static final String ERR_TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ERR_ACTOR_REQUIRED = "ACTOR_REQUIRED";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final Set<String> APPROVER_AUTHORITIES = Set.of(
            EntraRoleAuthorities.authorityFor("DealDesk"),
            EntraRoleAuthorities.authorityFor("SalesVP"),
            EntraRoleAuthorities.authorityFor("CFO"));

    private final DecisionInboxRepository repository;
    private final Clock clock;

    @Autowired
    public DecisionInboxService(DecisionInboxRepository repository) {
        this(repository, Clock.systemUTC());
    }

    DecisionInboxService(DecisionInboxRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public DecisionReviewCardView publishCard(PublishDecisionCardRequest request) {
        if (request == null || isBlank(request.tenantId()) || isBlank(request.subjectType())
                || isBlank(request.subjectId()) || request.subjectRevision() < 1
                || isBlank(request.decisionQuestion()) || isBlank(request.businessRuleVerdict())
                || request.expiresAt() == null) {
            throw new BusinessException("Invalid decision inbox card payload",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        Instant now = clock.instant();
        String tenant = request.tenantId().strip();
        String subjectType = request.subjectType().strip().toUpperCase(Locale.ROOT);
        String subjectId = request.subjectId().strip();

        // N6.2: arriving newer revision immediately invalidates any older OPEN cards for the same subject.
        repository.markPriorOpenCardsStale(tenant, subjectType, subjectId, request.subjectRevision(), now);

        StoredCardRow row = new StoredCardRow(
                UUID.randomUUID(),
                tenant,
                subjectType,
                subjectId,
                request.subjectRevision(),
                request.decisionQuestion().strip(),
                request.businessRuleVerdict().strip(),
                request.businessRuleTier(),
                safeList(request.businessRuleReasonCodes()),
                request.modelRecommendedActionId(),
                request.modelConfidence(),
                request.modelId(),
                request.advisoryEvaluationId(),
                safeList(request.evidenceCitations()),
                safeList(request.missingInformation()),
                safeList(request.alternatives()),
                safeList(request.revisionDiff()),
                DecisionCardStatus.OPEN,
                request.expiresAt(),
                now,
                now);
        repository.insertCard(row);
        return toViewerCard(row, Set.of());
    }

    @Transactional(readOnly = true)
    public List<DecisionReviewCardView> listCards() {
        String tenant = requireVerifiedTenant();
        Set<String> authorities = currentAuthorities();
        return repository.listTenantCards(tenant).stream()
                .map(row -> toViewerCard(row, authorities))
                .toList();
    }

    @Transactional(readOnly = true)
    public DecisionReviewCardView getCard(UUID cardId) {
        String tenant = requireVerifiedTenant();
        Set<String> authorities = currentAuthorities();
        StoredCardRow row = repository.findCardById(tenant, cardId)
                .orElseThrow(() -> new ResourceNotFoundException("DecisionInboxCard", cardId.toString()));
        return toViewerCard(row, authorities);
    }

    @Transactional
    public DecisionInboxActionResponse submitAction(UUID cardId, SubmitDecisionInboxActionRequest request) {
        String tenant = requireVerifiedTenant();
        String actorId = requireVerifiedActor();
        Set<String> authorities = currentAuthorities();

        if (request == null || isBlank(request.action())) {
            throw new BusinessException("Action is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        if (isBlank(request.idempotencyKey())) {
            throw new BusinessException("idempotencyKey is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_IDEMPOTENCY_KEY_REQUIRED);
        }

        // N6.1: parse action strictly against allowed advisory inbox actions; binding APPROVE/REJECT refused 403!
        DecisionInboxAction action = parseAuthorizedInboxAction(request.action(), authorities);

        StoredCardRow card = repository.findCardById(tenant, cardId)
                .orElseThrow(() -> new ResourceNotFoundException("DecisionInboxCard", cardId.toString()));

        // N6.2: idempotent repeat submit check before mutating state
        String idemKey = request.idempotencyKey().strip();
        Optional<StoredDispositionRow> replay = repository.findDispositionByIdempotencyKey(tenant, cardId, idemKey);
        if (replay.isPresent()) {
            StoredDispositionRow existing = replay.get();
            Optional<StoredTelemetryRow> telemetry = repository.findTelemetryByDispositionId(tenant, existing.id());
            return new DecisionInboxActionResponse(
                    existing.id(),
                    existing.cardId(),
                    existing.subjectRevision(),
                    existing.actionType(),
                    existing.routedOwningService(),
                    false,
                    false,
                    false,
                    true,
                    telemetry.map(StoredTelemetryRow::id).orElse(null),
                    telemetry.map(StoredTelemetryRow::dismissalReasonCode).orElse(null),
                    existing.createdAt());
        }

        // N6.2: stale revision check — return latest revision + explicit revisionDiff so UI blocks stale submit
        Optional<StoredCardRow> latestOpt = repository.findLatestCardForSubject(
                tenant, card.subjectType(), card.subjectId());
        int currentRevision = latestOpt.map(StoredCardRow::subjectRevision).orElse(card.subjectRevision());
        if (card.status() == DecisionCardStatus.STALE
                || request.expectedSubjectRevision() != card.subjectRevision()
                || currentRevision > card.subjectRevision()) {
            List<RevisionDiffEntry> diff = latestOpt.map(StoredCardRow::revisionDiff).orElse(card.revisionDiff());
            throw new StaleDecisionCardException(new StaleRevisionConflictView(
                    cardId,
                    request.expectedSubjectRevision(),
                    currentRevision,
                    diff,
                    "Decision card revision " + request.expectedSubjectRevision()
                            + " is stale; current subject revision is " + currentRevision));
        }

        Instant now = clock.instant();
        if (card.expiresAt() != null && now.isAfter(card.expiresAt())) {
            repository.updateCardStatus(tenant, cardId, DecisionCardStatus.EXPIRED, now);
            throw new BusinessException("Decision card has expired", HttpStatus.CONFLICT, ERR_CARD_EXPIRED);
        }

        // N6.2: at most one disposition per subject revision
        if (repository.findDispositionForRevision(tenant, cardId, card.subjectRevision()).isPresent()) {
            throw new BusinessException("Decision card revision already actioned",
                    HttpStatus.CONFLICT, ERR_REVISION_ALREADY_ACTIONED);
        }

        // N6.2: DISMISS requires a valid evaluation-quality reason stored separately from binding decision records
        DismissalQualityReason dismissalReason = null;
        if (action == DecisionInboxAction.DISMISS) {
            dismissalReason = parseDismissalReason(request.dismissalReasonCode());
        }

        String routedOwningService = routeForAction(action, card.subjectType());
        UUID dispositionId = UUID.randomUUID();
        String rolesJoined = String.join(",", authorities.stream().sorted().toList());

        StoredDispositionRow disposition = new StoredDispositionRow(
                dispositionId,
                tenant,
                cardId,
                card.subjectRevision(),
                idemKey,
                actorId,
                rolesJoined,
                action,
                routedOwningService,
                false, // NEVER creates commercial mutation, approval, or external communication
                request.comment(),
                now);
        repository.insertDisposition(disposition);

        UUID telemetryId = null;
        if (action == DecisionInboxAction.DISMISS) {
            telemetryId = UUID.randomUUID();
            repository.insertDismissalTelemetry(new StoredTelemetryRow(
                    telemetryId,
                    tenant,
                    dispositionId,
                    cardId,
                    card.advisoryEvaluationId(),
                    dismissalReason.name(),
                    request.comment(),
                    actorId,
                    now));
            repository.updateCardStatus(tenant, cardId, DecisionCardStatus.DISMISSED, now);
        } else {
            repository.updateCardStatus(tenant, cardId, DecisionCardStatus.ACTIONED, now);
        }

        return new DecisionInboxActionResponse(
                dispositionId,
                cardId,
                card.subjectRevision(),
                action,
                routedOwningService,
                false,
                false,
                false,
                false,
                telemetryId,
                dismissalReason == null ? null : dismissalReason.name(),
                now);
    }

    private DecisionReviewCardView toViewerCard(StoredCardRow row, Set<String> viewerAuthorities) {
        // N6.3: filter citations strictly by viewer authority; NEVER leak restricted file metadata/content/URL
        List<AuthorizedCitationView> authorized = new ArrayList<>();
        int redactedCount = 0;
        for (EvidenceCitation cit : safeList(row.evidenceCitations())) {
            if (isBlank(cit.requiredAuthority()) || viewerAuthorities.contains(cit.requiredAuthority().strip())) {
                authorized.add(new AuthorizedCitationView(
                        cit.citationId(), cit.title(), cit.documentRef(), cit.excerpt(), cit.url()));
            } else {
                redactedCount++;
            }
        }

        DecisionCardStatus effectiveStatus = row.status();
        if (effectiveStatus == DecisionCardStatus.OPEN
                && row.expiresAt() != null
                && clock.instant().isAfter(row.expiresAt())) {
            effectiveStatus = DecisionCardStatus.EXPIRED;
        }

        // N6.1: non-approvers are strictly limited to PROPOSE_DRAFT / REQUEST_EVIDENCE;
        // approvers (DealDesk/SalesVP/CFO) also get ACKNOWLEDGE / DISMISS (binding APPROVE/REJECT stay on owning APIs).
        List<DecisionInboxAction> permitted = permittedActionsFor(viewerAuthorities);

        return new DecisionReviewCardView(
                row.id(),
                row.tenantId(),
                row.subjectType(),
                row.subjectId(),
                row.subjectRevision(),
                row.decisionQuestion(),
                new BusinessRuleResultView(
                        row.businessRuleVerdict(),
                        row.businessRuleTier(),
                        safeList(row.businessRuleReasonCodes())),
                new ModelAdviceView(
                        row.modelRecommendedActionId(),
                        DecisionInboxModels.approvedLabelFor(row.modelRecommendedActionId()),
                        row.modelConfidence(),
                        row.modelId(),
                        row.advisoryEvaluationId(),
                        false),
                permitted,
                List.copyOf(authorized),
                redactedCount,
                safeList(row.missingInformation()),
                safeList(row.alternatives()),
                safeList(row.revisionDiff()),
                effectiveStatus,
                row.expiresAt(),
                row.createdAt());
    }

    static boolean hasApprovalAuthority(Set<String> authorities) {
        return authorities != null && authorities.stream().anyMatch(APPROVER_AUTHORITIES::contains);
    }

    static List<DecisionInboxAction> permittedActionsFor(Set<String> authorities) {
        if (hasApprovalAuthority(authorities)) {
            return List.of(
                    DecisionInboxAction.PROPOSE_DRAFT,
                    DecisionInboxAction.REQUEST_EVIDENCE,
                    DecisionInboxAction.ACKNOWLEDGE,
                    DecisionInboxAction.DISMISS);
        }
        return List.of(
                DecisionInboxAction.PROPOSE_DRAFT,
                DecisionInboxAction.REQUEST_EVIDENCE);
    }

    private static DecisionInboxAction parseAuthorizedInboxAction(String rawAction, Set<String> authorities) {
        String normalized = rawAction.trim().toUpperCase(Locale.ROOT);
        DecisionInboxAction action;
        try {
            action = DecisionInboxAction.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Action " + normalized + " is not permitted from the advisory decision inbox; use the owning workflow API",
                    HttpStatus.FORBIDDEN,
                    ERR_AUTHORITY_FORBIDDEN);
        }
        if (!permittedActionsFor(authorities).contains(action)) {
            throw new BusinessException(
                    "Action " + action + " requires approval authority; non-approvers are limited to PROPOSE_DRAFT or REQUEST_EVIDENCE",
                    HttpStatus.FORBIDDEN,
                    ERR_AUTHORITY_FORBIDDEN);
        }
        return action;
    }

    private static DismissalQualityReason parseDismissalReason(String rawReason) {
        if (isBlank(rawReason)) {
            throw new BusinessException("Dismissal quality reason code is required",
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_DISMISSAL_REASON_REQUIRED);
        }
        try {
            return DismissalQualityReason.valueOf(rawReason.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Unsupported dismissal quality reason: " + rawReason,
                    HttpStatus.UNPROCESSABLE_CONTENT, ERR_DISMISSAL_REASON_REQUIRED);
        }
    }

    private static String routeForAction(DecisionInboxAction action, String subjectType) {
        return switch (action) {
            case PROPOSE_DRAFT -> subjectType.toLowerCase(Locale.ROOT) + "-service:draft-proposal";
            case REQUEST_EVIDENCE -> subjectType.toLowerCase(Locale.ROOT) + "-service:evidence-request";
            case ACKNOWLEDGE -> "approval-routing:advisory-acknowledged";
            case DISMISS -> "approval-routing:advisory-dismissed";
        };
    }

    private static String requireVerifiedTenant() {
        return SecurityUtils.getCurrentUser()
                .map(UserContext::getTenantId)
                .filter(t -> !isBlank(t))
                .map(String::strip)
                .orElseThrow(() -> new BusinessException("Verified tenant claim (tid) is required",
                        HttpStatus.FORBIDDEN, ERR_TENANT_REQUIRED));
    }

    private static String requireVerifiedActor() {
        String actor = SecurityUtils.getCurrentUser()
                .map(UserContext::getUserId)
                .filter(u -> !isBlank(u))
                .map(String::strip)
                .orElse(null);
        if (actor == null || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actor)) {
            throw new BusinessException("Verified principal actor is required",
                    HttpStatus.FORBIDDEN, ERR_ACTOR_REQUIRED);
        }
        return actor;
    }

    private static Set<String> currentAuthorities() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::authorities)
                .orElse(Set.of());
    }

    private static <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
