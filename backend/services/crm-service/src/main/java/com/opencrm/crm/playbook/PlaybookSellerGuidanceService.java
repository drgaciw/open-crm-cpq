package com.opencrm.crm.playbook;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactInput;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.MissingFactStatus;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendation;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.PlaybookQuestionRecommendationRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.RecordSellerPlaybookResponseRequest;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerPlaybookResponseRecord;
import com.opencrm.crm.playbook.PlaybookSellerGuidanceDtos.SellerResponseOutcome;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * DRG-486 (BC-13-02, Decision A5.1 / A5.2) missing-fact playbook guidance and seller response service.
 *
 * <p>Structurally decoupled from {@code com.opencrm.crm.deal.*} ({@code GUIDANCE} module boundary):
 * <ul>
 *   <li>Selects the next permitted playbook question targeting the highest-priority missing fact for
 *       the current opportunity stage and versioned playbook definition.</li>
 *   <li>Records seller responses bound to {@code (tenantId, opportunityId, opportunityRevision,
 *       playbookVersion, questionId, actorId, respondedAt)} without changing opportunity stage,
 *       probability, or weighted pipeline amount.</li>
 *   <li>Keeps unanswered, deferred, or pending-evidence facts strictly as {@link MissingFactStatus#MISSING_EVIDENCE}
 *       or {@link MissingFactStatus#UNKNOWN} — never coercing missing evidence into negative observations or failed gates.</li>
 * </ul>
 */
@Service
public class PlaybookSellerGuidanceService {

    public static final String ERR_AUTHENTICATION_REQUIRED = "AUTHENTICATION_REQUIRED";
    public static final String ERR_TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String ERR_ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String ERR_QUESTION_NOT_PERMITTED_FOR_STAGE = "PLAYBOOK_QUESTION_NOT_PERMITTED_FOR_STAGE";
    public static final String ERR_INVALID_REQUEST = "PLAYBOOK_GUIDANCE_INVALID";

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final String PURCHASE_AUTHORITY_FACT = "PURCHASE_AUTHORITY_BUYING_ROLE";

    private static final Map<String, List<String>> FACT_KEYWORDS = Map.of(
            PURCHASE_AUTHORITY_FACT, List.of("purchase authority", "economic buyer", "decision maker", "buyer role", "who signs", "buyer"),
            "COMMERCIAL_VALUE_OR_CLOSE_DATE", List.of("budget", "commercial value", "amount", "close date", "timeline"),
            "ACCEPTED_QUOTE", List.of("quote", "proposal", "sign-off", "acceptance"),
            "NEXT_STEP", List.of("next step", "follow-up", "follow up", "commitment"),
            "ACCOUNT_LINKED", List.of("account", "organization", "company")
    );

    private final PlaybookRepository playbookRepository;
    private final PlaybookStepRepository playbookStepRepository;
    private final Clock clock;

    private final Map<OpportunityTenantKey, List<SellerPlaybookResponseRecord>> responsesByOpportunity =
            new ConcurrentHashMap<>();

    @Autowired
    public PlaybookSellerGuidanceService(
            PlaybookRepository playbookRepository,
            PlaybookStepRepository playbookStepRepository,
            ObjectProvider<Clock> clockProvider) {
        this(playbookRepository, playbookStepRepository, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    public PlaybookSellerGuidanceService(
            PlaybookRepository playbookRepository,
            PlaybookStepRepository playbookStepRepository,
            Clock clock) {
        this.playbookRepository = playbookRepository;
        this.playbookStepRepository = playbookStepRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional(readOnly = true)
    public PlaybookQuestionRecommendation recommendNextQuestion(PlaybookQuestionRecommendationRequest request) {
        String tenantId = requireVerifiedTenant();
        if (request == null || request.playbookId() == null || request.opportunityId() == null || request.opportunityRevision() < 0) {
            throw new BusinessException(
                    "playbookId, opportunityId, and non-negative opportunityRevision are required",
                    HttpStatus.BAD_REQUEST,
                    ERR_INVALID_REQUEST);
        }

        Playbook playbook = playbookRepository.findActiveById(request.playbookId())
                .orElseThrow(() -> new ResourceNotFoundException("Playbook", request.playbookId()));
        PlaybookStage stage = PlaybookStage.fromKey(request.stageKey());
        int playbookVersion = resolvePlaybookVersion(playbook);

        Set<Long> completedSteps = request.completedStepIds() == null ? Set.of() : request.completedStepIds();
        Set<Long> confirmedQuestionIds = confirmedQuestionIds(tenantId, request.opportunityId(), playbook.getId(), playbookVersion);

        List<PlaybookStep> stageSteps = playbookStepRepository.findActiveForStage(playbook.getId(), stage).stream()
                .filter(step -> step != null && !step.isDeleted() && step.getStage() == stage)
                .filter(step -> step.getId() == null || !completedSteps.contains(step.getId()))
                .sorted(Comparator.comparingInt(PlaybookStep::getSortOrder)
                        .thenComparing(PlaybookStep::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<StepQuestionCandidate> candidates = new ArrayList<>();
        for (PlaybookStep step : stageSteps) {
            List<PlaybookQuestion> questions = activeOrderedQuestions(step);
            for (PlaybookQuestion question : questions) {
                if (question.getId() != null && confirmedQuestionIds.contains(question.getId())) {
                    continue;
                }
                candidates.add(new StepQuestionCandidate(step, question));
            }
        }

        List<MissingFactInput> orderedMissing = orderMissingFacts(request.missingFacts());
        MissingFactInput topMissing = orderedMissing.isEmpty() ? null : orderedMissing.getFirst();

        StepQuestionCandidate selected = selectBestCandidate(candidates, orderedMissing);
        if (selected == null) {
            return new PlaybookQuestionRecommendation(
                    tenantId,
                    playbook.getId(),
                    playbookVersion,
                    request.opportunityId(),
                    request.opportunityRevision(),
                    stage.storedKey(),
                    null,
                    null,
                    null,
                    topMissing == null ? null : topMissing.factCode(),
                    topMissing == null ? null : topMissing.status(),
                    false,
                    false,
                    orderedMissing);
        }

        MissingFactInput matchedFact = selected.matchedFact() != null ? selected.matchedFact() : topMissing;
        return new PlaybookQuestionRecommendation(
                tenantId,
                playbook.getId(),
                playbookVersion,
                request.opportunityId(),
                request.opportunityRevision(),
                stage.storedKey(),
                selected.step().getId(),
                selected.question().getId(),
                selected.question().getPrompt(),
                matchedFact == null ? null : matchedFact.factCode(),
                matchedFact == null ? MissingFactStatus.MISSING_EVIDENCE : matchedFact.status(),
                false,
                false,
                orderedMissing);
    }

    @Transactional(readOnly = true)
    public SellerPlaybookResponseRecord recordSellerResponse(RecordSellerPlaybookResponseRequest request) {
        String tenantId = requireVerifiedTenant();
        String actorId = requireVerifiedActor();
        if (request == null
                || request.playbookId() == null
                || request.opportunityId() == null
                || request.opportunityRevision() < 0
                || request.stepId() == null
                || request.questionId() == null
                || request.responseOutcome() == null) {
            throw new BusinessException(
                    "playbookId, opportunityId, opportunityRevision, stepId, questionId, and responseOutcome are required",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ERR_INVALID_REQUEST);
        }

        Playbook playbook = playbookRepository.findActiveById(request.playbookId())
                .orElseThrow(() -> new ResourceNotFoundException("Playbook", request.playbookId()));
        PlaybookStage stage = PlaybookStage.fromKey(request.stageKey());
        int playbookVersion = resolvePlaybookVersion(playbook);

        List<PlaybookStep> stageSteps = playbookStepRepository.findActiveForStage(playbook.getId(), stage);
        PlaybookStep matchedStep = stageSteps.stream()
                .filter(step -> step != null && !step.isDeleted() && step.getStage() == stage)
                .filter(step -> request.stepId().equals(step.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(
                        "Step " + request.stepId() + " is not permitted for playbook " + playbook.getId()
                                + " at stage " + stage.storedKey(),
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        ERR_QUESTION_NOT_PERMITTED_FOR_STAGE));

        activeOrderedQuestions(matchedStep).stream()
                .filter(q -> request.questionId().equals(q.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("PlaybookQuestion", request.questionId()));

        MissingFactStatus resultingStatus = switch (request.responseOutcome()) {
            case CONFIRMED_FACT -> null;
            case DEFERRED, EVIDENCE_REQUESTED -> MissingFactStatus.MISSING_EVIDENCE;
            case STILL_UNKNOWN -> MissingFactStatus.UNKNOWN;
        };

        Instant now = clock.instant();
        SellerPlaybookResponseRecord record = new SellerPlaybookResponseRecord(
                UUID.randomUUID(),
                tenantId,
                request.opportunityId(),
                request.opportunityRevision(),
                playbook.getId(),
                playbookVersion,
                matchedStep.getId(),
                request.questionId(),
                stage.storedKey(),
                normalizeOptional(request.targetedMissingFactCode()),
                request.responseOutcome(),
                resultingStatus,
                false,
                normalizeOptional(request.responseDetail()),
                actorId,
                now,
                false,
                false,
                false);

        OpportunityTenantKey key = new OpportunityTenantKey(tenantId, request.opportunityId());
        responsesByOpportunity.compute(key, (k, existing) -> {
            List<SellerPlaybookResponseRecord> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            updated.add(record);
            return List.copyOf(updated);
        });
        return record;
    }

    public List<SellerPlaybookResponseRecord> listSellerResponses(Long opportunityId) {
        String tenantId = requireVerifiedTenant();
        if (opportunityId == null) {
            return List.of();
        }
        return responsesByOpportunity.getOrDefault(new OpportunityTenantKey(tenantId, opportunityId), List.of());
    }

    public List<SellerPlaybookResponseRecord> listSellerResponsesForRevision(Long opportunityId, long opportunityRevision) {
        return listSellerResponses(opportunityId).stream()
                .filter(r -> r.opportunityRevision() == opportunityRevision)
                .toList();
    }

    private Set<Long> confirmedQuestionIds(String tenantId, Long opportunityId, Long playbookId, int playbookVersion) {
        return responsesByOpportunity.getOrDefault(new OpportunityTenantKey(tenantId, opportunityId), List.of()).stream()
                .filter(r -> playbookId.equals(r.playbookId()) && r.playbookVersion() == playbookVersion)
                .filter(r -> r.responseOutcome() == SellerResponseOutcome.CONFIRMED_FACT)
                .map(SellerPlaybookResponseRecord::questionId)
                .collect(Collectors.toSet());
    }

    private static List<MissingFactInput> orderMissingFacts(List<MissingFactInput> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream()
                .filter(item -> item != null)
                .sorted(Comparator.comparingInt(MissingFactInput::priority)
                        .thenComparing(item -> PURCHASE_AUTHORITY_FACT.equals(item.factCode()) ? 0 : 1)
                        .thenComparing(MissingFactInput::factCode))
                .toList();
    }

    private static StepQuestionCandidate selectBestCandidate(
            List<StepQuestionCandidate> candidates,
            List<MissingFactInput> orderedMissing) {
        if (candidates.isEmpty()) {
            return null;
        }
        for (MissingFactInput missing : orderedMissing) {
            List<String> keywords = keywordsFor(missing.factCode());
            for (StepQuestionCandidate candidate : candidates) {
                String lowerPrompt = candidate.question().getPrompt().toLowerCase(Locale.ROOT);
                if (keywords.stream().anyMatch(lowerPrompt::contains)) {
                    return candidate.withMatchedFact(missing);
                }
            }
        }
        return candidates.getFirst();
    }

    private static List<String> keywordsFor(String factCode) {
        List<String> mapped = FACT_KEYWORDS.get(factCode);
        if (mapped != null) {
            return mapped;
        }
        String normalized = factCode.toLowerCase(Locale.ROOT).replace('_', ' ').trim();
        return normalized.isEmpty() ? List.of() : List.of(normalized);
    }

    private static List<PlaybookQuestion> activeOrderedQuestions(PlaybookStep step) {
        if (step.getQuestions() == null) {
            return List.of();
        }
        return step.getQuestions().stream()
                .filter(q -> q != null && !q.isDeleted())
                .sorted(Comparator.comparingInt(PlaybookQuestion::getSortOrder)
                        .thenComparing(PlaybookQuestion::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    private static int resolvePlaybookVersion(Playbook playbook) {
        return playbook.getDefinitionVersion() == null || playbook.getDefinitionVersion() < 1
                ? 1
                : playbook.getDefinitionVersion();
    }

    private static String normalizeOptional(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static String requireVerifiedTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for playbook guidance",
                        HttpStatus.UNAUTHORIZED,
                        ERR_AUTHENTICATION_REQUIRED));
        String tenantId = user.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException(
                    "Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN,
                    ERR_TENANT_REQUIRED);
        }
        return tenantId.trim();
    }

    private static String requireVerifiedActor() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "Verified principal actor is required",
                        HttpStatus.FORBIDDEN,
                        ERR_ACTOR_REQUIRED));
        String actor = user.getUserId() == null ? null : user.getUserId().trim();
        String displayName = user.getDisplayName() == null ? null : user.getDisplayName().trim();
        if (actor == null || actor.isBlank()
                || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(actor)
                || FORBIDDEN_GENERIC_ACTOR.equalsIgnoreCase(displayName)) {
            throw new BusinessException(
                    "Verified principal actor is required",
                    HttpStatus.FORBIDDEN,
                    ERR_ACTOR_REQUIRED);
        }
        return actor;
    }

    private record OpportunityTenantKey(String tenantId, Long opportunityId) {
    }

    private record StepQuestionCandidate(PlaybookStep step, PlaybookQuestion question, MissingFactInput matchedFact) {
        StepQuestionCandidate(PlaybookStep step, PlaybookQuestion question) {
            this(step, question, null);
        }

        StepQuestionCandidate withMatchedFact(MissingFactInput fact) {
            return new StepQuestionCandidate(step, question, fact);
        }
    }
}
