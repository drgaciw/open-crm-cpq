package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.buyingrole.BuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRole;
import com.opencrm.crm.buyingrole.DealBuyingRoleRepository;
import com.opencrm.crm.deal.SellerReadinessDtos.ContributingFact;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessAssessment;
import com.opencrm.crm.deal.SellerReadinessDtos.SellerReadinessResponse;
import com.opencrm.crm.lead.Lead;
import com.opencrm.crm.lead.LeadRepository;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * DRG-503 (A5.1 / A5.2) read-only actionable seller readiness service.
 *
 * <p>Strictly separated from {@link WinLossForecastService} weighted pipeline forecasts and opportunity
 * stage probability: readiness measures qualification completeness on an explicit horizon
 * ({@code QUALIFICATION_30D} or {@code USEFUL_FOLLOW_UP_7D}), always reports
 * {@code calibratedOutcomeModelApproved = false} and {@code forecastProbabilityUnchanged = true},
 * never mutates {@link Deal#getProbability()} or weighted totals, preserves the
 * {@code OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE} close-won guard, and tracks missing evidence strictly
 * in {@code missingItems} without converting missing data into negative facts.
 */
@Service
@Transactional(readOnly = true)
public class SellerReadinessService {

    public static final String READINESS_LABEL = "QUALIFICATION_READINESS";
    public static final String HORIZON_QUALIFICATION_30D = "QUALIFICATION_30D";
    public static final String HORIZON_FOLLOW_UP_7D = "USEFUL_FOLLOW_UP_7D";
    public static final String CLOSE_WON_GUARD = "OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE";

    private static final Set<String> ALLOWED_HORIZONS = Set.of(
            HORIZON_QUALIFICATION_30D,
            HORIZON_FOLLOW_UP_7D
    );
    private static final Set<BuyingRole> PURCHASE_AUTHORITY_ROLES = Set.of(
            BuyingRole.DECISION_MAKER,
            BuyingRole.ECONOMIC_BUYER
    );

    private final DealRepository dealRepository;
    private final LeadRepository leadRepository;
    private final DealBuyingRoleRepository buyingRoleRepository;
    private final Clock clock;

    @Autowired
    public SellerReadinessService(
            DealRepository dealRepository,
            LeadRepository leadRepository,
            DealBuyingRoleRepository buyingRoleRepository,
            ObjectProvider<Clock> clockProvider) {
        this(dealRepository, leadRepository, buyingRoleRepository, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    SellerReadinessService(
            DealRepository dealRepository,
            LeadRepository leadRepository,
            DealBuyingRoleRepository buyingRoleRepository,
            Clock clock) {
        this.dealRepository = dealRepository;
        this.leadRepository = leadRepository;
        this.buyingRoleRepository = buyingRoleRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public SellerReadinessResponse evaluateReadiness(Long dealId, Long leadId, String requestedHorizon) {
        String tenantId = requireVerifiedTenant();
        if (dealId != null && leadId != null) {
            throw new BusinessException(
                    "Specify either dealId or leadId, not both",
                    HttpStatus.BAD_REQUEST,
                    "AMBIGUOUS_READINESS_TARGET");
        }
        Instant now = clock.instant();

        if (dealId != null) {
            String horizon = resolveHorizon(requestedHorizon, HORIZON_QUALIFICATION_30D);
            Deal deal = dealRepository.findById(dealId)
                    .filter(d -> !d.isDeleted())
                    .orElseThrow(() -> new ResourceNotFoundException("Deal", dealId));
            SellerReadinessAssessment assessment = assessDeal(deal, horizon, now);
            return singleAssessmentResponse(tenantId, assessment, now);
        }

        if (leadId != null) {
            String horizon = resolveHorizon(requestedHorizon, HORIZON_FOLLOW_UP_7D);
            Lead lead = leadRepository.findById(leadId)
                    .filter(l -> !l.isDeleted())
                    .orElseThrow(() -> new ResourceNotFoundException("Lead", leadId));
            SellerReadinessAssessment assessment = assessLead(lead, horizon, now);
            return singleAssessmentResponse(tenantId, assessment, now);
        }

        String horizon = resolveHorizon(requestedHorizon, HORIZON_QUALIFICATION_30D);
        List<SellerReadinessAssessment> assessments = dealRepository.findAllByDeletedFalse().stream()
                .filter(d -> d != null && !d.isDeleted())
                .filter(d -> d.getStage() != DealStage.WON && d.getStage() != DealStage.LOST)
                .sorted(Comparator.comparing((Deal item) -> item.getId(), Comparator.nullsLast(Comparator.naturalOrder())))
                .map(d -> assessDeal(d, horizon, now))
                .toList();

        return new SellerReadinessResponse(
                tenantId,
                "OPPORTUNITY",
                horizon,
                READINESS_LABEL,
                false,
                true,
                null,
                null,
                List.of(),
                List.of(),
                null,
                CLOSE_WON_GUARD,
                assessments,
                now
        );
    }

    private SellerReadinessAssessment assessDeal(Deal deal, String horizon, Instant now) {
        List<ContributingFact> contributingFacts = new ArrayList<>();
        List<String> missingItems = new ArrayList<>();
        List<Instant> observedTimestamps = new ArrayList<>();
        if (deal.getCreatedAt() != null) {
            observedTimestamps.add(deal.getCreatedAt());
        }
        if (deal.getUpdatedAt() != null) {
            observedTimestamps.add(deal.getUpdatedAt());
        }

        int score = 0;

        if (deal.getOrganization() != null) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "ACCOUNT_LINKED", "Account organization is linked to the opportunity", 20, deal.getCreatedAt()));
        } else {
            missingItems.add("ACCOUNT_LINKED");
        }

        List<DealBuyingRole> roles = deal.getId() != null
                ? buyingRoleRepository.findActiveByDealId(deal.getId())
                : List.of();
        Instant latestRoleObserved = null;
        boolean hasPurchaseAuthority = false;
        for (DealBuyingRole assignment : roles) {
            if (assignment == null) {
                continue;
            }
            Instant ts = assignment.getUpdatedAt() != null ? assignment.getUpdatedAt() : assignment.getCreatedAt();
            if (ts != null) {
                observedTimestamps.add(ts);
                if (latestRoleObserved == null || ts.isAfter(latestRoleObserved)) {
                    latestRoleObserved = ts;
                }
            }
            if (assignment.getRole() != null && PURCHASE_AUTHORITY_ROLES.contains(assignment.getRole())) {
                hasPurchaseAuthority = true;
            }
        }
        if (hasPurchaseAuthority) {
            score += 25;
            contributingFacts.add(new ContributingFact(
                    "PURCHASE_AUTHORITY_CONFIRMED",
                    "Buying committee includes a Decision Maker or Economic Buyer",
                    25,
                    latestRoleObserved != null ? latestRoleObserved : deal.getUpdatedAt()));
        } else {
            // A5.2: missing buying role stays in missingItems — NEVER converted into a negative fact.
            missingItems.add("PURCHASE_AUTHORITY_BUYING_ROLE");
        }

        if (deal.getAmount() != null && deal.getAmount().signum() > 0 && deal.getExpectedCloseDate() != null) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "COMMERCIAL_VALUE_AND_CLOSE_DATE",
                    "Opportunity amount and expected close date are recorded",
                    20,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add("COMMERCIAL_VALUE_OR_CLOSE_DATE");
        }

        if (deal.getNextStep() != null && !deal.getNextStep().isBlank()) {
            score += 15;
            contributingFacts.add(new ContributingFact(
                    "NEXT_STEP_DEFINED",
                    "Committed next step is recorded",
                    15,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add("NEXT_STEP");
        }

        boolean acceptedQuoteLinked = deal.getAcceptedQuoteId() != null && !deal.getAcceptedQuoteId().isBlank();
        if (acceptedQuoteLinked) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "ACCEPTED_QUOTE_LINKED",
                    "Accepted quote is linked (satisfies OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE)",
                    20,
                    deal.getUpdatedAt() != null ? deal.getUpdatedAt() : deal.getCreatedAt()));
        } else {
            missingItems.add("ACCEPTED_QUOTE");
        }

        String nextQuestion = chooseDealPlaybookQuestion(missingItems);
        long evidenceAgeDays = computeEvidenceAgeDays(observedTimestamps, now);

        return new SellerReadinessAssessment(
                "OPPORTUNITY",
                deal.getId(),
                deal.getName(),
                horizon,
                Math.min(100, Math.max(0, score)),
                READINESS_LABEL,
                false,
                true,
                CLOSE_WON_GUARD,
                acceptedQuoteLinked,
                evidenceAgeDays,
                List.copyOf(contributingFacts),
                List.copyOf(missingItems),
                nextQuestion
        );
    }

    private SellerReadinessAssessment assessLead(Lead lead, String horizon, Instant now) {
        List<ContributingFact> contributingFacts = new ArrayList<>();
        List<String> missingItems = new ArrayList<>();
        List<Instant> observedTimestamps = new ArrayList<>();
        if (lead.getCreatedAt() != null) {
            observedTimestamps.add(lead.getCreatedAt());
        }
        if (lead.getUpdatedAt() != null) {
            observedTimestamps.add(lead.getUpdatedAt());
        }
        if (lead.getLastContactedAt() != null) {
            observedTimestamps.add(lead.getLastContactedAt());
        } else if (lead.getFirstContactedAt() != null) {
            observedTimestamps.add(lead.getFirstContactedAt());
        }

        int score = 0;
        if (lead.getContact() != null) {
            score += 25;
            contributingFacts.add(new ContributingFact(
                    "CONTACT_LINKED", "Primary contact is linked to the lead", 25, lead.getCreatedAt()));
        } else {
            missingItems.add("CONTACT_LINKED");
        }
        if (lead.getOrganization() != null) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "ACCOUNT_LINKED", "Organization is linked to the lead", 20, lead.getCreatedAt()));
        } else {
            missingItems.add("ACCOUNT_LINKED");
        }
        Instant contactTs = lead.getLastContactedAt() != null ? lead.getLastContactedAt() : lead.getFirstContactedAt();
        if (contactTs != null) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "BUYER_CONTACTED", "Initial or recent buyer outreach is recorded", 20, contactTs));
        } else {
            missingItems.add("BUYER_OUTREACH");
        }
        if (lead.getEstimatedValue() != null && lead.getEstimatedValue().signum() > 0) {
            score += 15;
            contributingFacts.add(new ContributingFact(
                    "ESTIMATED_VALUE_RECORDED", "Estimated commercial value is recorded", 15, lead.getUpdatedAt()));
        } else {
            missingItems.add("ESTIMATED_VALUE");
        }
        if (lead.getNextAction() != null && !lead.getNextAction().isBlank()) {
            score += 20;
            contributingFacts.add(new ContributingFact(
                    "NEXT_ACTION_DEFINED", "Next follow-up action is scheduled", 20, lead.getUpdatedAt()));
        } else {
            missingItems.add("NEXT_ACTION");
        }

        String nextQuestion = chooseLeadPlaybookQuestion(missingItems);
        long evidenceAgeDays = computeEvidenceAgeDays(observedTimestamps, now);

        return new SellerReadinessAssessment(
                "LEAD",
                lead.getId(),
                lead.getTitle(),
                horizon,
                Math.min(100, Math.max(0, score)),
                READINESS_LABEL,
                false,
                true,
                CLOSE_WON_GUARD,
                false,
                evidenceAgeDays,
                List.copyOf(contributingFacts),
                List.copyOf(missingItems),
                nextQuestion
        );
    }

    private static SellerReadinessResponse singleAssessmentResponse(
            String tenantId,
            SellerReadinessAssessment assessment,
            Instant now) {
        return new SellerReadinessResponse(
                tenantId,
                assessment.targetType(),
                assessment.horizon(),
                assessment.readinessLabel(),
                false,
                true,
                assessment.readinessScore(),
                assessment.evidenceAgeDays(),
                assessment.contributingFacts(),
                assessment.missingItems(),
                assessment.nextPlaybookQuestion(),
                assessment.closeWonGuard(),
                List.of(assessment),
                now
        );
    }

    private static String chooseDealPlaybookQuestion(List<String> missingItems) {
        if (missingItems.contains("PURCHASE_AUTHORITY_BUYING_ROLE")) {
            return "Confirm who holds purchase authority (Decision Maker or Economic Buyer) for this opportunity.";
        }
        if (missingItems.contains("ACCOUNT_LINKED")) {
            return "Link the customer account organization to this opportunity.";
        }
        if (missingItems.contains("COMMERCIAL_VALUE_OR_CLOSE_DATE")) {
            return "Confirm the target commercial value and expected close date with the buyer.";
        }
        if (missingItems.contains("NEXT_STEP")) {
            return "Agree on a dated next step with the buying committee.";
        }
        if (missingItems.contains("ACCEPTED_QUOTE")) {
            return "Generate and secure customer acceptance on a formal quote (required before closing WON: OPPORTUNITY_WON_REQUIRES_ACCEPTED_QUOTE).";
        }
        return "All qualification readiness inputs are present; proceed to quote acceptance and close review.";
    }

    private static String chooseLeadPlaybookQuestion(List<String> missingItems) {
        if (missingItems.contains("CONTACT_LINKED")) {
            return "Identify and link the primary buyer contact on this lead.";
        }
        if (missingItems.contains("BUYER_OUTREACH")) {
            return "Record initial outreach and confirm buyer interest within the 7-day follow-up window.";
        }
        if (missingItems.contains("ACCOUNT_LINKED")) {
            return "Associate the lead with its target customer organization.";
        }
        if (missingItems.contains("ESTIMATED_VALUE")) {
            return "Confirm budget range or estimated commercial value during discovery.";
        }
        if (missingItems.contains("NEXT_ACTION")) {
            return "Schedule a concrete next follow-up action with the prospect.";
        }
        return "Lead follow-up readiness checks are complete; confirm qualification for opportunity conversion.";
    }

    private static long computeEvidenceAgeDays(List<Instant> timestamps, Instant now) {
        Instant freshest = timestamps.stream()
                .filter(ts -> ts != null)
                .max(Comparator.naturalOrder())
                .orElse(now);
        return Math.max(0L, ChronoUnit.DAYS.between(freshest, now));
    }

    private static String resolveHorizon(String raw, String defaultHorizon) {
        if (raw == null || raw.isBlank()) {
            return defaultHorizon;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_HORIZONS.contains(normalized)) {
            throw new BusinessException(
                    "Invalid readiness horizon '" + raw.trim() + "'; expected QUALIFICATION_30D or USEFUL_FOLLOW_UP_7D",
                    HttpStatus.BAD_REQUEST,
                    "INVALID_READINESS_HORIZON");
        }
        return normalized;
    }

    private static String requireVerifiedTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for seller readiness analytics",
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
}
