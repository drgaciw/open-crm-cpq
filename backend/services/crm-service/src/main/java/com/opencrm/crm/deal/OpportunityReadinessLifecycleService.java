package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.buyingrole.BuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRoleRepository;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ContributingFactItem;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.EvidenceClassification;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.MissingEvidenceItem;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeRecord;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeRequest;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ObjectiveOutcomeType;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.OpportunityReadinessSnapshot;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTargetOutcome;
import com.opencrm.crm.deal.OpportunityReadinessLifecycleDtos.ReadinessTrend;
import com.opencrm.crm.lead.Lead;
import com.opencrm.crm.lead.LeadRepository;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * DRG-485 (BC-13-01, Decision A5.1 / A5.2) opportunity lifecycle readiness service.
 *
 * <p>Guarantees:
 * <ul>
 *   <li><b>A5.1:</b> Every readiness evaluation names an explicit target outcome and horizon in days,
 *       labels scores strictly as {@code READINESS_INDEX} when no calibrated outcome model is approved
 *       ({@code calibratedOutcomeModelApproved = false}), tracks trend/delta and evidence freshness,
 *       never writes readiness as forecast probability, and leaves opportunity weighted pipeline totals unchanged.</li>
 *   <li><b>A5.2:</b> Tracks unknown purchase authority and other absent signals strictly as
 *       {@link EvidenceClassification#MISSING_EVIDENCE} (never negative observations), preserves the
 *       {@code OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE} close-won guard even under a high advisory signal,
 *       and binds objective outcomes ({@code QUALIFIED} / {@code WON} / {@code LOST}) immutably to the
 *       original opportunity revision and {@code readinessEvaluationId} without rewriting historical revisions.</li>
 * </ul>
 */
@Service
public class OpportunityReadinessLifecycleService {

    public static final String ERR_INVALID_HORIZON = "INVALID_READINESS_HORIZON";
    public static final String ERR_ACTOR_REQUIRED = "ACTOR_REQUIRED";
    public static final String ERR_OUTCOME_ALREADY_RECORDED = "OBJECTIVE_OUTCOME_ALREADY_RECORDED";
    public static final String ERR_OUTCOME_INVALID = "INVALID_OBJECTIVE_OUTCOME";
    public static final String ERR_CLOSE_WON_REQUIRES_QUOTE = OpportunityReadinessLifecycleDtos.CLOSE_WON_GUARD;

    private static final String FORBIDDEN_GENERIC_ACTOR = "SYSTEM";
    private static final Set<BuyingRole> PURCHASE_AUTHORITY_ROLES = Set.of(
            BuyingRole.DECISION_MAKER,
            BuyingRole.ECONOMIC_BUYER
    );

    private final DealRepository dealRepository;
    private final LeadRepository leadRepository;
    private final DealBuyingRoleRepository buyingRoleRepository;
    private final Clock clock;

    private final Map<SnapshotKey, OpportunityReadinessSnapshot> snapshotsById = new ConcurrentHashMap<>();
    private final Map<TargetKey, List<OpportunityReadinessSnapshot>> historyByTarget = new ConcurrentHashMap<>();
    private final Map<SnapshotKey, ObjectiveOutcomeRecord> outcomesByEvaluation = new ConcurrentHashMap<>();

    @Autowired
    public OpportunityReadinessLifecycleService(
            DealRepository dealRepository,
            LeadRepository leadRepository,
            DealBuyingRoleRepository buyingRoleRepository,
            ObjectProvider<Clock> clockProvider) {
        this(dealRepository, leadRepository, buyingRoleRepository, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    OpportunityReadinessLifecycleService(
            DealRepository dealRepository,
            LeadRepository leadRepository,
            DealBuyingRoleRepository buyingRoleRepository,
            Clock clock) {
        this.dealRepository = dealRepository;
        this.leadRepository = leadRepository;
        this.buyingRoleRepository = buyingRoleRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional(readOnly = true)
    public OpportunityReadinessSnapshot evaluateOpportunityReadiness(
            Long dealId,
            ReadinessTargetOutcome requestedTarget,
            Integer requestedHorizonDays,
            String advisorySignal) {
        String tenantId = requireVerifiedTenant();
        if (dealId == null) {
            throw new BusinessException("dealId is required", HttpStatus.BAD_REQUEST, "DEAL_ID_REQUIRED");
        }
        ReadinessTargetOutcome target = requestedTarget == null ? ReadinessTargetOutcome.QUALIFICATION : requestedTarget;
        int horizonDays = resolveHorizonDays(requestedHorizonDays, target.defaultHorizonDays());

        Deal deal = dealRepository.findById(dealId)
                .filter(d -> !d.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Deal", dealId));

        Instant now = clock.instant();
        Integer probabilityBefore = deal.getProbability();
        BigDecimal weightedBefore = resolveWeightedAmount(deal);
        long revision = deal.getVersion() != null ? deal.getVersion() : 0L;

        List<ContributingFactItem> contributingFacts = new ArrayList<>();
        List<MissingEvidenceItem> missingItems = new ArrayList<>();
        List<Instant> observedTimestamps = new ArrayList<>();
        addIfPresent(observedTimestamps, deal.getCreatedAt());
        addIfPresent(observedTimestamps, deal.getUpdatedAt());

        int score = 0;

        if (deal.getOrganization() != null) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "ACCOUNT_LINKED",
                    EvidenceClassification.OBSERVED_POSITIVE,
                    "Account organization is linked to the opportunity",
                    20,
                    deal.getCreatedAt() != null ? deal.getCreatedAt() : now));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "ACCOUNT_LINKED",
                    EvidenceClassification.MISSING_EVIDENCE,
                    "Customer account organization has not been linked yet",
                    "Link the customer account organization to this opportunity."));
        }

        List<DealBuyingRole> roles = deal.getId() != null
                ? buyingRoleRepository.findActiveByDealId(deal.getId())
                : List.of();
        Instant latestRoleTs = null;
        boolean hasPurchaseAuthority = false;
        for (DealBuyingRole assignment : roles) {
            if (assignment == null) {
                continue;
            }
            Instant ts = assignment.getUpdatedAt() != null ? assignment.getUpdatedAt() : assignment.getCreatedAt();
            addIfPresent(observedTimestamps, ts);
            if (ts != null && (latestRoleTs == null || ts.isAfter(latestRoleTs))) {
                latestRoleTs = ts;
            }
            if (assignment.getRole() != null && PURCHASE_AUTHORITY_ROLES.contains(assignment.getRole())) {
                hasPurchaseAuthority = true;
            }
        }
        if (hasPurchaseAuthority) {
            score += 25;
            contributingFacts.add(new ContributingFactItem(
                    "PURCHASE_AUTHORITY_CONFIRMED",
                    EvidenceClassification.OBSERVED_POSITIVE,
                    "Buying committee includes a Decision Maker or Economic Buyer",
                    25,
                    latestRoleTs != null ? latestRoleTs : deal.getUpdatedAt()));
        } else {
            // A5.2: unknown purchase authority is MISSING_EVIDENCE, NEVER a negative observation/penalty.
            missingItems.add(new MissingEvidenceItem(
                    "PURCHASE_AUTHORITY_BUYING_ROLE",
                    EvidenceClassification.MISSING_EVIDENCE,
                    "Purchase authority / economic buyer role is unknown",
                    "Confirm who holds purchase authority (Decision Maker or Economic Buyer) for this opportunity."));
        }

        if (deal.getAmount() != null && deal.getAmount().signum() > 0 && deal.getExpectedCloseDate() != null) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "COMMERCIAL_VALUE_AND_CLOSE_DATE",
                    EvidenceClassification.OBSERVED_POSITIVE,
                    "Opportunity amount and expected close date are recorded",
                    20,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "COMMERCIAL_VALUE_OR_CLOSE_DATE",
                    EvidenceClassification.MISSING_EVIDENCE,
                    "Commercial value or expected close date is not yet recorded",
                    "Confirm the target commercial value and expected close date with the buyer."));
        }

        if (deal.getNextStep() != null && !deal.getNextStep().isBlank()) {
            score += 15;
            contributingFacts.add(new ContributingFactItem(
                    "NEXT_STEP_DEFINED",
                    EvidenceClassification.OBSERVED_POSITIVE,
                    "Committed next step is recorded",
                    15,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "NEXT_STEP",
                    EvidenceClassification.MISSING_EVIDENCE,
                    "Next buyer commitment step is not yet recorded",
                    "Agree on a dated next step with the buying committee."));
        }

        boolean acceptedQuoteLinked = deal.getAcceptedQuoteId() != null && !deal.getAcceptedQuoteId().isBlank();
        if (acceptedQuoteLinked) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "ACCEPTED_QUOTE_LINKED",
                    EvidenceClassification.OBSERVED_POSITIVE,
                    "Accepted quote is linked (satisfies OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE)",
                    20,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "ACCEPTED_QUOTE",
                    EvidenceClassification.MISSING_EVIDENCE,
                    "No accepted quote is linked to this opportunity",
                    "Generate and secure customer acceptance on a formal quote (required before closing WON: OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE)."));
        }

        int boundedScore = Math.min(100, Math.max(0, score));
        Instant evidenceDate = freshestTimestamp(observedTimestamps, now);
        long evidenceAgeDays = Math.max(0L, ChronoUnit.DAYS.between(evidenceDate, now));
        String suggestedNextAction = chooseSuggestedNextAction(missingItems);

        Integer probabilityAfter = deal.getProbability();
        BigDecimal weightedAfter = resolveWeightedAmount(deal);

        TargetKey targetKey = new TargetKey(tenantId, "OPPORTUNITY", deal.getId());
        TrendCalculation trendCalc = computeTrend(targetKey, boundedScore);

        UUID evaluationId = UUID.randomUUID();
        OpportunityReadinessSnapshot snapshot = new OpportunityReadinessSnapshot(
                evaluationId,
                tenantId,
                "OPPORTUNITY",
                deal.getId(),
                deal.getName(),
                revision,
                target.code(),
                horizonDays,
                boundedScore,
                OpportunityReadinessLifecycleDtos.READINESS_INDEX_LABEL,
                false,
                false,
                sameBigDecimal(weightedBefore, weightedAfter) && java.util.Objects.equals(probabilityBefore, probabilityAfter),
                probabilityBefore,
                probabilityAfter,
                weightedBefore,
                weightedAfter,
                trendCalc.trend(),
                trendCalc.delta(),
                evidenceDate,
                evidenceAgeDays,
                normalizeOptional(advisorySignal),
                OpportunityReadinessLifecycleDtos.CLOSE_WON_GUARD,
                acceptedQuoteLinked,
                acceptedQuoteLinked,
                List.copyOf(contributingFacts),
                List.copyOf(missingItems),
                suggestedNextAction,
                now);

        storeSnapshot(targetKey, snapshot);
        return snapshot;
    }

    @Transactional(readOnly = true)
    public OpportunityReadinessSnapshot evaluateLeadReadiness(
            Long leadId,
            ReadinessTargetOutcome requestedTarget,
            Integer requestedHorizonDays) {
        String tenantId = requireVerifiedTenant();
        if (leadId == null) {
            throw new BusinessException("leadId is required", HttpStatus.BAD_REQUEST, "LEAD_ID_REQUIRED");
        }
        ReadinessTargetOutcome target = requestedTarget == null ? ReadinessTargetOutcome.FOLLOW_UP_USEFUL : requestedTarget;
        int horizonDays = resolveHorizonDays(requestedHorizonDays, target.defaultHorizonDays());

        Lead lead = leadRepository.findById(leadId)
                .filter(l -> !l.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Lead", leadId));

        Instant now = clock.instant();
        long revision = lead.getVersion() != null ? lead.getVersion() : 0L;

        List<ContributingFactItem> contributingFacts = new ArrayList<>();
        List<MissingEvidenceItem> missingItems = new ArrayList<>();
        List<Instant> observedTimestamps = new ArrayList<>();
        addIfPresent(observedTimestamps, lead.getCreatedAt());
        addIfPresent(observedTimestamps, lead.getUpdatedAt());
        addIfPresent(observedTimestamps, lead.getLastContactedAt() != null ? lead.getLastContactedAt() : lead.getFirstContactedAt());

        int score = 0;
        if (lead.getContact() != null) {
            score += 25;
            contributingFacts.add(new ContributingFactItem(
                    "CONTACT_LINKED", EvidenceClassification.OBSERVED_POSITIVE,
                    "Primary contact is linked to the lead", 25,
                    lead.getCreatedAt() != null ? lead.getCreatedAt() : now));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "CONTACT_LINKED", EvidenceClassification.MISSING_EVIDENCE,
                    "Primary buyer contact is not yet linked",
                    "Identify and link the primary buyer contact on this lead."));
        }
        if (lead.getOrganization() != null) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "ACCOUNT_LINKED", EvidenceClassification.OBSERVED_POSITIVE,
                    "Organization is linked to the lead", 20,
                    lead.getCreatedAt() != null ? lead.getCreatedAt() : now));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "ACCOUNT_LINKED", EvidenceClassification.MISSING_EVIDENCE,
                    "Target customer organization is not yet linked",
                    "Associate the lead with its target customer organization."));
        }
        Instant contactTs = lead.getLastContactedAt() != null ? lead.getLastContactedAt() : lead.getFirstContactedAt();
        if (contactTs != null) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "BUYER_CONTACTED", EvidenceClassification.OBSERVED_POSITIVE,
                    "Initial or recent buyer outreach is recorded", 20, contactTs));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "BUYER_OUTREACH", EvidenceClassification.MISSING_EVIDENCE,
                    "Initial buyer outreach has not been recorded yet",
                    "Record initial outreach and confirm buyer interest within the 7-day follow-up window."));
        }
        if (lead.getEstimatedValue() != null && lead.getEstimatedValue().signum() > 0) {
            score += 15;
            contributingFacts.add(new ContributingFactItem(
                    "ESTIMATED_VALUE_RECORDED", EvidenceClassification.OBSERVED_POSITIVE,
                    "Estimated commercial value is recorded", 15,
                    lead.getUpdatedAt() != null ? lead.getUpdatedAt() : now));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "ESTIMATED_VALUE", EvidenceClassification.MISSING_EVIDENCE,
                    "Budget range or estimated commercial value is unknown",
                    "Confirm budget range or estimated commercial value during discovery."));
        }
        if (lead.getNextAction() != null && !lead.getNextAction().isBlank()) {
            score += 20;
            contributingFacts.add(new ContributingFactItem(
                    "NEXT_ACTION_DEFINED", EvidenceClassification.OBSERVED_POSITIVE,
                    "Next follow-up action is scheduled", 20,
                    lead.getUpdatedAt() != null ? lead.getUpdatedAt() : now));
        } else {
            missingItems.add(new MissingEvidenceItem(
                    "NEXT_ACTION", EvidenceClassification.MISSING_EVIDENCE,
                    "Next follow-up action is not scheduled yet",
                    "Schedule a concrete next follow-up action with the prospect."));
        }

        int boundedScore = Math.min(100, Math.max(0, score));
        Instant evidenceDate = freshestTimestamp(observedTimestamps, now);
        long evidenceAgeDays = Math.max(0L, ChronoUnit.DAYS.between(evidenceDate, now));
        String suggestedNextAction = missingItems.isEmpty()
                ? "Lead follow-up readiness checks are complete; confirm qualification for opportunity conversion."
                : missingItems.getFirst().suggestedNextAction();

        TargetKey targetKey = new TargetKey(tenantId, "LEAD", lead.getId());
        TrendCalculation trendCalc = computeTrend(targetKey, boundedScore);

        OpportunityReadinessSnapshot snapshot = new OpportunityReadinessSnapshot(
                UUID.randomUUID(),
                tenantId,
                "LEAD",
                lead.getId(),
                lead.getTitle(),
                revision,
                target.code(),
                horizonDays,
                boundedScore,
                OpportunityReadinessLifecycleDtos.READINESS_INDEX_LABEL,
                false,
                false,
                true,
                null,
                null,
                null,
                null,
                trendCalc.trend(),
                trendCalc.delta(),
                evidenceDate,
                evidenceAgeDays,
                null,
                OpportunityReadinessLifecycleDtos.CLOSE_WON_GUARD,
                false,
                false,
                List.copyOf(contributingFacts),
                List.copyOf(missingItems),
                suggestedNextAction,
                now);

        storeSnapshot(targetKey, snapshot);
        return snapshot;
    }

    /**
     * A5.2: captures an objective outcome ({@code QUALIFIED}, {@code WON}, {@code LOST}) bound immutably
     * to the original opportunity revision and {@code readinessEvaluationId} so cohort evaluation
     * ({@code DRG-1073}) never rewrites historical revisions.
     */
    @Transactional(readOnly = true)
    public ObjectiveOutcomeRecord recordObjectiveOutcome(ObjectiveOutcomeRequest request) {
        String tenantId = requireVerifiedTenant();
        String actorId = requireVerifiedActor();
        if (request == null || request.readinessEvaluationId() == null || request.outcomeType() == null) {
            throw new BusinessException(
                    "readinessEvaluationId and outcomeType are required",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    ERR_OUTCOME_INVALID);
        }

        SnapshotKey key = new SnapshotKey(tenantId, request.readinessEvaluationId());
        OpportunityReadinessSnapshot originalSnapshot = snapshotsById.get(key);
        if (originalSnapshot == null || !"OPPORTUNITY".equals(originalSnapshot.targetType())) {
            throw new ResourceNotFoundException("OpportunityReadinessSnapshot", request.readinessEvaluationId().toString());
        }

        Deal currentDeal = dealRepository.findById(originalSnapshot.targetId())
                .filter(d -> !d.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Deal", originalSnapshot.targetId()));

        String acceptedQuoteId = normalizeOptional(currentDeal.getAcceptedQuoteId());
        if (request.outcomeType() == ObjectiveOutcomeType.WON) {
            // A5.2: preserve close-won guard — NEVER record a WON objective outcome without an accepted quote.
            if (acceptedQuoteId == null) {
                throw new BusinessException(
                        "An opportunity cannot be won without an accepted quote",
                        HttpStatus.BAD_REQUEST,
                        ERR_CLOSE_WON_REQUIRES_QUOTE);
            }
            if (request.acceptedQuoteId() != null
                    && !request.acceptedQuoteId().isBlank()
                    && !acceptedQuoteId.equals(request.acceptedQuoteId().trim())) {
                throw new BusinessException(
                        "Accepted quote id does not match the opportunity's recorded accepted quote",
                        HttpStatus.CONFLICT,
                        ERR_OUTCOME_INVALID);
            }
        }

        Instant now = clock.instant();
        Instant occurredAt = request.occurredAt() != null ? request.occurredAt() : now;
        long recordedAtRevision = currentDeal.getVersion() != null ? currentDeal.getVersion() : 0L;

        ObjectiveOutcomeRecord candidate = new ObjectiveOutcomeRecord(
                UUID.randomUUID(),
                tenantId,
                originalSnapshot.readinessEvaluationId(),
                originalSnapshot.targetId(),
                originalSnapshot.opportunityRevision(),
                recordedAtRevision,
                originalSnapshot.readinessScore(),
                originalSnapshot.scoreLabel(),
                originalSnapshot.targetOutcome(),
                originalSnapshot.horizonDays(),
                request.outcomeType(),
                request.outcomeType() == ObjectiveOutcomeType.WON ? acceptedQuoteId : null,
                normalizeOptional(request.lostReason()),
                actorId,
                occurredAt,
                now);

        ObjectiveOutcomeRecord existing = outcomesByEvaluation.putIfAbsent(key, candidate);
        if (existing != null) {
            throw new BusinessException(
                    "Objective outcome already recorded for readiness evaluation " + originalSnapshot.readinessEvaluationId()
                            + "; historical revision outcomes are immutable",
                    HttpStatus.CONFLICT,
                    ERR_OUTCOME_ALREADY_RECORDED);
        }
        return candidate;
    }

    public Optional<OpportunityReadinessSnapshot> getSnapshot(UUID readinessEvaluationId) {
        String tenantId = requireVerifiedTenant();
        if (readinessEvaluationId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshotsById.get(new SnapshotKey(tenantId, readinessEvaluationId)));
    }

    public List<ObjectiveOutcomeRecord> listOutcomesForOpportunity(Long opportunityId) {
        String tenantId = requireVerifiedTenant();
        if (opportunityId == null) {
            return List.of();
        }
        return outcomesByEvaluation.values().stream()
                .filter(record -> record.tenantId().equals(tenantId) && opportunityId.equals(record.opportunityId()))
                .sorted(Comparator.comparingLong(ObjectiveOutcomeRecord::originalOpportunityRevision)
                        .thenComparing(ObjectiveOutcomeRecord::recordedAt))
                .toList();
    }

    private void storeSnapshot(TargetKey targetKey, OpportunityReadinessSnapshot snapshot) {
        snapshotsById.put(new SnapshotKey(snapshot.tenantId(), snapshot.readinessEvaluationId()), snapshot);
        historyByTarget.compute(targetKey, (k, existing) -> {
            List<OpportunityReadinessSnapshot> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
            updated.add(snapshot);
            return List.copyOf(updated);
        });
    }

    private TrendCalculation computeTrend(TargetKey targetKey, int currentScore) {
        List<OpportunityReadinessSnapshot> prior = historyByTarget.get(targetKey);
        if (prior == null || prior.isEmpty()) {
            return new TrendCalculation(ReadinessTrend.BASELINE, null);
        }
        int previousScore = prior.getLast().readinessScore();
        int delta = currentScore - previousScore;
        if (delta > 0) {
            return new TrendCalculation(ReadinessTrend.IMPROVING, delta);
        }
        if (delta < 0) {
            return new TrendCalculation(ReadinessTrend.DECLINING, delta);
        }
        return new TrendCalculation(ReadinessTrend.STABLE, 0);
    }

    private static String chooseSuggestedNextAction(List<MissingEvidenceItem> missingItems) {
        for (String priorityCode : List.of(
                "PURCHASE_AUTHORITY_BUYING_ROLE",
                "ACCOUNT_LINKED",
                "COMMERCIAL_VALUE_OR_CLOSE_DATE",
                "NEXT_STEP",
                "ACCEPTED_QUOTE")) {
            for (MissingEvidenceItem item : missingItems) {
                if (priorityCode.equals(item.factCode())) {
                    return item.suggestedNextAction();
                }
            }
        }
        return "All qualification readiness inputs are present; proceed to quote acceptance and close review.";
    }

    private static BigDecimal resolveWeightedAmount(Deal deal) {
        if (deal.getBaseWeightedAmount() != null) {
            return deal.getBaseWeightedAmount();
        }
        if (deal.getWeightedAmount() != null) {
            return deal.getWeightedAmount();
        }
        if (deal.getAmount() != null && deal.getProbability() != null) {
            return deal.getAmount()
                    .multiply(BigDecimal.valueOf(deal.getProbability()))
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static boolean sameBigDecimal(BigDecimal left, BigDecimal right) {
        if (left == null || right == null) {
            return left == right;
        }
        return left.compareTo(right) == 0;
    }

    private static int resolveHorizonDays(Integer requested, int defaultDays) {
        if (requested == null) {
            return defaultDays;
        }
        if (requested < 1 || requested > 365) {
            throw new BusinessException(
                    "Horizon days must be between 1 and 365",
                    HttpStatus.BAD_REQUEST,
                    ERR_INVALID_HORIZON);
        }
        return requested;
    }

    private static Instant freshestTimestamp(List<Instant> timestamps, Instant fallback) {
        return timestamps.stream()
                .filter(ts -> ts != null)
                .max(Comparator.naturalOrder())
                .orElse(fallback);
    }

    private static void addIfPresent(List<Instant> target, Instant ts) {
        if (ts != null) {
            target.add(ts);
        }
    }

    private static String normalizeOptional(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static String requireVerifiedTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for opportunity readiness",
                        HttpStatus.UNAUTHORIZED,
                        WinLossForecastService.AUTHENTICATION_REQUIRED));
        String tenantId = user.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException(
                    "Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN,
                    WinLossForecastService.TENANT_REQUIRED);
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

    private record SnapshotKey(String tenantId, UUID evaluationId) {
    }

    private record TargetKey(String tenantId, String targetType, Long targetId) {
    }

    private record TrendCalculation(ReadinessTrend trend, Integer delta) {
    }
}
