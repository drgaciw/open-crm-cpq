package com.opencrm.crm.guided;

import com.opencrm.common.event.EventContractRegistry;
import com.opencrm.common.event.OutboxEventPublisher;
import com.opencrm.common.event.dto.SolutionDerivedEvent;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.recommendation.EligibilityGate;
import com.opencrm.crm.recommendation.FailClosedEligibilityGate;
import com.opencrm.crm.recommendation.RecommendationSubject;
import com.opencrm.crm.recommendation.ScopedEligibilityDecision;
import com.opencrm.security.CurrentActor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * StartGuidedSession, AnswerQuestion, and DeriveSolution (DRG-487 / BC-13-03).
 *
 * <p>DeriveSolution chooses a product and pre-selected options with {@link NeedsSolutionDerivation},
 * then asks {@link ConfigurationSessionStarter} to open a configuration session. Recommendations
 * stay advisory: this service does not complete the configuration and does not mark a deal won.
 * {@link EventContractRegistry#SOLUTION_DERIVED_V1} is published from this class only.
 */
@Slf4j
@Service
@Transactional
public class GuidedSellingService {

    public static final String ELIGIBILITY_STALE_OR_RESTRICTED = "ELIGIBILITY_STALE_OR_RESTRICTED";
    public static final String CONFIGURATION_CONSTRAINT_IMMUTABLE = "CONFIGURATION_CONSTRAINT_IMMUTABLE";

    private final GuidedSellingSessionRepository sessions;
    private final ConfigurationSessionStarter configurationSessionStarter;
    private final OutboxEventPublisher outboxEventPublisher;
    private final CurrentActor currentActor;
    private final ObjectProvider<EligibilityGate> eligibilityGateProvider;
    private final EligibilityGate directEligibilityGate;

    /** Existing 4-arg constructor preserved 100% for backward compatibility. */
    public GuidedSellingService(
            GuidedSellingSessionRepository sessions,
            ConfigurationSessionStarter configurationSessionStarter,
            OutboxEventPublisher outboxEventPublisher,
            CurrentActor currentActor) {
        this.sessions = sessions;
        this.configurationSessionStarter = configurationSessionStarter;
        this.outboxEventPublisher = outboxEventPublisher;
        this.currentActor = currentActor;
        this.eligibilityGateProvider = null;
        this.directEligibilityGate = null;
    }

    @Autowired
    public GuidedSellingService(
            GuidedSellingSessionRepository sessions,
            ConfigurationSessionStarter configurationSessionStarter,
            OutboxEventPublisher outboxEventPublisher,
            CurrentActor currentActor,
            ObjectProvider<EligibilityGate> eligibilityGateProvider) {
        this.sessions = sessions;
        this.configurationSessionStarter = configurationSessionStarter;
        this.outboxEventPublisher = outboxEventPublisher;
        this.currentActor = currentActor;
        this.eligibilityGateProvider = eligibilityGateProvider;
        this.directEligibilityGate = null;
    }

    public GuidedSellingService(
            GuidedSellingSessionRepository sessions,
            ConfigurationSessionStarter configurationSessionStarter,
            OutboxEventPublisher outboxEventPublisher,
            CurrentActor currentActor,
            EligibilityGate eligibilityGate) {
        this.sessions = sessions;
        this.configurationSessionStarter = configurationSessionStarter;
        this.outboxEventPublisher = outboxEventPublisher;
        this.currentActor = currentActor;
        this.eligibilityGateProvider = null;
        this.directEligibilityGate = eligibilityGate;
    }

    public GuidedSessionDto start(StartGuidedSessionRequest request) {
        Long dealId = request == null ? null : request.getDealId();
        if (dealId != null && dealId <= 0) {
            throw new BusinessException("Deal id must be positive", "GUIDED_DEAL_INVALID");
        }
        GuidedSellingSession session = new GuidedSellingSession();
        session.setUuid(UUID.randomUUID().toString());
        session.setDealId(dealId);
        session.setStatus(GuidedSessionStatus.OPEN);
        session.setSellerActor(currentActor.id());
        session.setRecordedLocally(false);
        return toDto(sessions.save(session));
    }

    public GuidedSessionDto answer(Long sessionId, AnswerQuestionRequest request) {
        GuidedSellingSession session = requireOpen(sessionId);
        if (request == null) {
            throw new BusinessException("An answer is required", "GUIDED_ANSWER_REQUIRED");
        }
        String questionKey = NeedsSolutionDerivation.normalize(request.getQuestionKey());
        String answer = NeedsSolutionDerivation.normalize(request.getAnswer());
        if (questionKey.isEmpty() || answer.isEmpty()) {
            throw new BusinessException("Question key and answer are required", "GUIDED_ANSWER_REQUIRED");
        }
        if (questionKey.length() > 64 || answer.length() > 255) {
            throw new BusinessException("Question or answer is too long", "GUIDED_ANSWER_TOO_LONG");
        }
        NeedsSolutionDerivation.requireKnown(questionKey, answer);
        session.putAnswer(questionKey, answer);
        return toDto(sessions.save(session));
    }

    public GuidedSessionDto derive(Long sessionId) {
        GuidedSellingSession session = requireOpen(sessionId);
        NeedsSolutionDerivation.DerivedNeeds needs = NeedsSolutionDerivation.derive(session.answerMap());
        StartedConfiguration started = configurationSessionStarter.start(needs.productId(), needs.selections());
        Instant derivedAt = Instant.now();
        session.setProductId(started.productId());
        session.setConfigurationSessionId(started.configurationSessionId());
        session.setRecordedLocally(started.recordedLocally());
        session.setRationale(needs.rationale());
        session.setDerivedAt(derivedAt);
        session.setStatus(GuidedSessionStatus.DERIVED);
        session.replaceSelections(started.selections(), needs.rationale());
        sessions.save(session);

        outboxEventPublisher.publish(
                "GuidedSellingSession",
                session.getUuid(),
                EventContractRegistry.SOLUTION_DERIVED_V1,
                new SolutionDerivedEvent(
                        session.getUuid(),
                        session.getDealId(),
                        started.productId(),
                        started.selections(),
                        started.configurationSessionId(),
                        started.recordedLocally(),
                        true,
                        derivedAt));

        log.info("Derived advisory solution for guided session {} product {} recordedLocally {}",
                session.getUuid(), started.productId(), started.recordedLocally());
        return toDto(session);
    }

    @Transactional(readOnly = true)
    public GuidedSessionDto get(Long sessionId) {
        return toDto(requireSession(sessionId));
    }

    @Transactional(readOnly = true)
    public List<GuidedQuestionDto> questions() {
        return NeedsSolutionDerivation.catalog().stream()
                .map(question -> GuidedQuestionDto.builder()
                        .key(question.key())
                        .prompt(question.prompt())
                        .allowedValues(question.allowedValues())
                        .build())
                .toList();
    }

    /**
     * DRG-487 (A1.1): filters candidate guided offers through explicit scoped eligibility
     * ({@code accountId}, {@code channel}, {@code intent}, {@code releaseVersion}) BEFORE presenting
     * selection options. Records {@code openedEligibilityRevision} on the open session.
     */
    public GuidedPresentationResult presentEligibleOffers(
            Long sessionId,
            ScopedEligibilityDecision.EligibilityScope scope,
            List<GuidedOfferOption> candidateOffers) {
        GuidedSellingSession session = requireOpen(sessionId);
        if (candidateOffers == null || candidateOffers.isEmpty()) {
            return GuidedPresentationResult.verified(null, List.of());
        }
        Set<String> candidateIds = new LinkedHashSet<>();
        for (GuidedOfferOption offer : candidateOffers) {
            if (offer != null && offer.productId() != null) {
                candidateIds.add(offer.productId());
            }
        }
        ScopedEligibilityDecision.ScopedEligibilityResult evaluated =
                evaluateGuidedEligibility(session, scope, candidateIds);
        if (evaluated.isLookupUnavailable()) {
            return GuidedPresentationResult.retryableUnavailable(evaluated.retryMessage());
        }

        List<GuidedOfferOption> eligible = new ArrayList<>();
        for (GuidedOfferOption offer : candidateOffers) {
            if (offer != null && evaluated.isVerifiedEligible(offer.productId())) {
                eligible.add(offer);
            }
        }
        session.setOpenedEligibilityRevision(evaluated.eligibilityRevision());
        return GuidedPresentationResult.verified(evaluated.eligibilityRevision(), eligible);
    }

    /**
     * DRG-487 (A1.2): re-evaluates eligibility on line entry and rejects stale changed-assignment
     * selections with HTTP 422 {@code ELIGIBILITY_STALE_OR_RESTRICTED} without relaxing any
     * configuration constraint.
     */
    public GuidedSelectionVerification addSelection(
            Long sessionId,
            ScopedEligibilityDecision.EligibilityScope scope,
            GuidedOfferOption chosenOffer,
            Map<String, String> requestedOptionValues) {
        GuidedSellingSession session = requireOpen(sessionId);
        return verifyAndApplySelection(
                sessionId, scope, chosenOffer, session.getOpenedEligibilityRevision(), requestedOptionValues, false);
    }

    /**
     * DRG-487 (A1.2): re-evaluates eligibility on session submission against current rules and
     * opens configuration only when verified eligible with all configuration constraints intact.
     */
    public GuidedSelectionVerification submitSession(
            Long sessionId,
            ScopedEligibilityDecision.EligibilityScope scope,
            GuidedOfferOption chosenOffer,
            String openedEligibilityRevision,
            Map<String, String> requestedOptionValues) {
        return verifyAndApplySelection(
                sessionId, scope, chosenOffer, openedEligibilityRevision, requestedOptionValues, true);
    }

    /**
     * DRG-487 (A1.2): re-evaluates offer eligibility on entry/submission, rejects stale or restricted
     * assignments with HTTP 422 {@code ELIGIBILITY_STALE_OR_RESTRICTED} + authorized reason, and
     * enforces every required configuration constraint without relaxation.
     */
    public GuidedSelectionVerification verifyAndApplySelection(
            Long sessionId,
            ScopedEligibilityDecision.EligibilityScope scope,
            GuidedOfferOption chosenOffer,
            String openedEligibilityRevision,
            Map<String, String> requestedOptionValues,
            boolean startConfiguration) {
        GuidedSellingSession session = requireOpen(sessionId);
        if (chosenOffer == null || chosenOffer.productId() == null || chosenOffer.productId().isBlank()) {
            throw new BusinessException("Guided offer selection is required", HttpStatus.BAD_REQUEST, "GUIDED_OFFER_REQUIRED");
        }
        String effectiveOpenedRev = openedEligibilityRevision != null
                ? openedEligibilityRevision
                : session.getOpenedEligibilityRevision();

        ScopedEligibilityDecision.ScopedEligibilityResult currentEval =
                evaluateGuidedEligibility(session, scope, Set.of(chosenOffer.productId()));
        if (currentEval.isLookupUnavailable()) {
            throw new BusinessException(
                    currentEval.retryMessage(),
                    HttpStatus.SERVICE_UNAVAILABLE,
                    FailClosedEligibilityGate.ELIGIBILITY_LOOKUP_UNAVAILABLE);
        }

        ScopedEligibilityDecision.CandidateDecision decision = currentEval.decisionFor(chosenOffer.productId());
        if (!decision.isVerifiedEligible()) {
            String reasonCode = decision.reasonCode() == null || decision.reasonCode().isBlank()
                    ? "ASSIGNMENT_RESTRICTED" : decision.reasonCode();
            boolean revisionChanged = effectiveOpenedRev != null
                    && currentEval.eligibilityRevision() != null
                    && !effectiveOpenedRev.equals(currentEval.eligibilityRevision());
            String detail = revisionChanged
                    ? "Eligibility changed since session opened (revision " + effectiveOpenedRev
                            + " -> " + currentEval.eligibilityRevision() + "; reason: " + reasonCode + ")"
                    : "Selected offer is not eligible under current assignment rules (reason: " + reasonCode + ")";
            throw new BusinessException(
                    detail,
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ELIGIBILITY_STALE_OR_RESTRICTED);
        }

        Map<String, String> enforcedSelections = enforceConstraintsWithoutRelaxation(
                chosenOffer.requiredConstraints(), requestedOptionValues);

        session.setProductId(chosenOffer.productId());
        session.setRationale(chosenOffer.rationale());
        session.setOpenedEligibilityRevision(effectiveOpenedRev);
        session.setVerifiedEligibilityRevision(currentEval.eligibilityRevision());
        session.replaceSelections(enforcedSelections, chosenOffer.rationale());

        if (startConfiguration) {
            StartedConfiguration started = configurationSessionStarter.start(chosenOffer.productId(), enforcedSelections);
            session.setConfigurationSessionId(started.configurationSessionId());
            session.setRecordedLocally(started.recordedLocally());
            session.setDerivedAt(Instant.now());
            session.setStatus(GuidedSessionStatus.DERIVED);
        }
        sessions.save(session);

        return new GuidedSelectionVerification(
                session.getId(),
                chosenOffer.productId(),
                effectiveOpenedRev,
                currentEval.eligibilityRevision(),
                enforcedSelections,
                true);
    }

    private ScopedEligibilityDecision.ScopedEligibilityResult evaluateGuidedEligibility(
            GuidedSellingSession session,
            ScopedEligibilityDecision.EligibilityScope scope,
            Set<String> candidateIds) {
        EligibilityGate gate = resolveEligibilityGate();
        if (gate == null) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility gate is unavailable for guided selling; please retry");
        }
        Long accountIdNum = tryParseLong(scope == null ? null : scope.accountId());
        RecommendationSubject subject = new RecommendationSubject(session.getDealId(), accountIdNum, null, null);
        ScopedEligibilityDecision.ScopedEligibilityResult result = gate.evaluate(subject, scope, candidateIds);
        if (result == null) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility gate returned no result; please retry");
        }
        return result;
    }

    private EligibilityGate resolveEligibilityGate() {
        if (directEligibilityGate != null) {
            return directEligibilityGate;
        }
        return eligibilityGateProvider == null ? null : eligibilityGateProvider.getIfAvailable();
    }

    private static Map<String, String> enforceConstraintsWithoutRelaxation(
            Map<String, String> requiredConstraints,
            Map<String, String> requestedOptionValues) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (requestedOptionValues != null) {
            requestedOptionValues.forEach((key, value) -> {
                if (key != null && !key.isBlank() && value != null && !value.isBlank()) {
                    merged.put(key.trim(), value.trim());
                }
            });
        }
        if (requiredConstraints != null) {
            for (Map.Entry<String, String> constraint : requiredConstraints.entrySet()) {
                String key = constraint.getKey();
                String requiredValue = constraint.getValue();
                if (requestedOptionValues != null && requestedOptionValues.containsKey(key)) {
                    String requested = requestedOptionValues.get(key);
                    if (requested == null || !Objects.equals(requiredValue, requested.trim())) {
                        throw new BusinessException(
                                "Configuration constraint '" + key + "' cannot be relaxed or overridden",
                                HttpStatus.UNPROCESSABLE_CONTENT,
                                CONFIGURATION_CONSTRAINT_IMMUTABLE);
                    }
                }
                merged.put(key, requiredValue);
            }
        }
        return Map.copyOf(merged);
    }

    private static Long tryParseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private GuidedSellingSession requireOpen(Long sessionId) {
        GuidedSellingSession session = requireSession(sessionId);
        if (session.getStatus() != GuidedSessionStatus.OPEN) {
            throw new BusinessException("This guided session is already derived",
                    HttpStatus.CONFLICT, "GUIDED_SESSION_ALREADY_DERIVED");
        }
        return session;
    }

    private GuidedSellingSession requireSession(Long sessionId) {
        if (sessionId == null) {
            throw new ResourceNotFoundException("GuidedSellingSession", "null");
        }
        return sessions.findByIdAndDeletedFalse(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("GuidedSellingSession", sessionId));
    }

    private static GuidedSessionDto toDto(GuidedSellingSession session) {
        boolean derived = session.getStatus() == GuidedSessionStatus.DERIVED;
        List<GuidedRecommendationDto> recommendations = new ArrayList<>();
        if (derived) {
            session.selectionMap().forEach((key, value) -> recommendations.add(GuidedRecommendationDto.builder()
                    .productId(session.getProductId())
                    .optionKey(key)
                    .optionValue(value)
                    .rationale(session.getRationale())
                    .advisory(true)
                    .build()));
        }
        return GuidedSessionDto.builder()
                .id(session.getId())
                .uuid(session.getUuid())
                .dealId(session.getDealId())
                .status(session.getStatus())
                .sellerActor(session.getSellerActor())
                .productId(session.getProductId())
                .configurationSessionId(session.getConfigurationSessionId())
                .recordedLocally(session.isRecordedLocally())
                .advisory(derived)
                .constraintNote(derived ? NeedsSolutionDerivation.CONSTRAINT_NOTE : null)
                .rationale(session.getRationale())
                .derivedAt(session.getDerivedAt())
                .answers(session.getAnswers().stream()
                        .map(answer -> GuidedAnswerDto.builder()
                                .questionKey(answer.getQuestionKey())
                                .answer(answer.getAnswerValue())
                                .build())
                        .toList())
                .selections(session.selectionMap())
                .recommendations(recommendations)
                .build();
    }
}
