package com.opencrm.crm.recommendation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.crm.deal.Deal;
import com.opencrm.crm.deal.DealRepository;
import com.opencrm.crm.deal.DealStage;
import com.opencrm.crm.organization.Organization;
import com.opencrm.crm.organization.OrganizationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Advisory product suggestions for one deal (ADR-015, DRG-488).
 *
 * <p>Reads the deal and its organization. Does not save, advance stage, mark won or lost, write a quote,
 * or change eligibility configuration. Eligibility filtering runs BEFORE ranking, counts, alternatives,
 * and explanations via the fail-closed {@link EligibilityGate}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendedProductsService {

    static final int PEER_WIN_LIMIT = 50;

    private static final Pageable PEER_WIN_PAGE = PageRequest.of(0, PEER_WIN_LIMIT);

    private final DealRepository dealRepository;
    private final OrganizationRepository organizationRepository;
    private final RecommendationEvidenceRepository evidenceRepository;
    private final EligibilityGate eligibilityGate;
    private final DeterministicProductRanker ranker;

    @Transactional(readOnly = true)
    public List<RecommendedProductDto> recommend(Long dealId) {
        return recommendScoped(dealId, null).recommendations();
    }

    /**
     * DRG-488 (A1.1): fail-closed scoped recommendation query. Excludes ineligible, omitted, or
     * unverified offers BEFORE ranking, counts, alternatives, and explanations. On lookup failure,
     * returns {@link ScopedEligibilityDecision.LookupStatus#RETRYABLE_UNAVAILABLE} without disclosing
     * any hidden candidate SKU, name, count, or rank.
     */
    public ScopedRecommendationResult recommendScoped(
            Long dealId,
            ScopedEligibilityDecision.EligibilityScope scope) {
        Deal deal = requireDeal(dealId);
        Organization organization = readOrganization(deal);
        RecommendationSubject subject = subjectOf(deal, organization);
        ScopedEligibilityDecision.EligibilityScope effectiveScope = effectiveScope(scope, organization);

        List<String> catalogIds = AdvisoryProductCatalog.PRODUCTS.stream()
                .map(product -> product.productId())
                .toList();
        ScopedEligibilityDecision.ScopedEligibilityResult gateResult =
                evaluateFailClosed(subject, effectiveScope, catalogIds);
        if (gateResult.isLookupUnavailable()) {
            log.debug("Eligibility lookup unavailable for deal {}; returning retryable status with zero disclosure", dealId);
            return ScopedRecommendationResult.retryableUnavailable(gateResult.retryMessage());
        }

        Set<String> eligibleIds = gateResult.eligibleIds(catalogIds);
        if (eligibleIds.isEmpty()) {
            return ScopedRecommendationResult.verified(gateResult.eligibilityRevision(), List.of());
        }

        List<Deal> accountHistory = organization == null
                ? List.of()
                : dealRepository.findAllByOrganization_Id(organization.getId());
        List<Deal> peerWins = peerWins(deal, organization);

        List<RecommendedProductDto> rankedEligible =
                ranker.rankEligible(deal, organization, accountHistory, peerWins, eligibleIds);
        log.debug("Advisory recommendations for deal {}: {} verified eligible candidates ranked",
                dealId, rankedEligible.size());
        return ScopedRecommendationResult.verified(gateResult.eligibilityRevision(), rankedEligible);
    }

    /**
     * DRG-488 (A1.1): filters an explicit candidate offer pool through the fail-closed eligibility gate
     * BEFORE ranking, counts, alternatives, and explanations. Restricted or omitted candidates (even at
     * rank 0.95) never enter the ranked list, total count, or alternatives while verified eligible
     * alternatives are preserved and ordered deterministically.
     */
    public ScopedRecommendationResult recommendCandidates(
            Long dealId,
            ScopedEligibilityDecision.EligibilityScope scope,
            List<RecommendedProductDto> candidatePool) {
        Deal deal = requireDeal(dealId);
        Organization organization = readOrganization(deal);
        if (candidatePool == null || candidatePool.isEmpty()) {
            return ScopedRecommendationResult.verified(null, List.of());
        }
        RecommendationSubject subject = subjectOf(deal, organization);
        ScopedEligibilityDecision.EligibilityScope effectiveScope = effectiveScope(scope, organization);

        Set<String> candidateIds = new LinkedHashSet<>();
        for (RecommendedProductDto item : candidatePool) {
            if (item != null && item.productId() != null) {
                candidateIds.add(item.productId());
            }
        }
        ScopedEligibilityDecision.ScopedEligibilityResult gateResult =
                evaluateFailClosed(subject, effectiveScope, candidateIds);
        if (gateResult.isLookupUnavailable()) {
            return ScopedRecommendationResult.retryableUnavailable(gateResult.retryMessage());
        }

        List<RecommendedProductDto> eligibleRanked = new ArrayList<>();
        for (RecommendedProductDto item : candidatePool) {
            if (item != null && gateResult.isVerifiedEligible(item.productId())) {
                eligibleRanked.add(item);
            }
        }
        eligibleRanked.sort(Comparator.comparing((RecommendedProductDto product) -> product.confidence()).reversed()
                .thenComparing(product -> product.productId()));
        return ScopedRecommendationResult.verified(gateResult.eligibilityRevision(), eligibleRanked);
    }

    /**
     * DRG-488 (A1.1): rejects direct entry of any restricted, omitted, or unverified SKU.
     */
    public ScopedEligibilityDecision.CandidateDecision validateDirectEntry(
            Long dealId,
            ScopedEligibilityDecision.EligibilityScope scope,
            String productId) {
        Deal deal = requireDeal(dealId);
        Organization organization = readOrganization(deal);
        if (productId == null || productId.isBlank()) {
            throw new BusinessException("Product identifier is required", HttpStatus.BAD_REQUEST, "PRODUCT_ID_REQUIRED");
        }
        String normalizedId = productId.trim();
        RecommendationSubject subject = subjectOf(deal, organization);
        ScopedEligibilityDecision.EligibilityScope effectiveScope = effectiveScope(scope, organization);

        ScopedEligibilityDecision.ScopedEligibilityResult gateResult =
                evaluateFailClosed(subject, effectiveScope, Set.of(normalizedId));
        if (gateResult.isLookupUnavailable()) {
            throw new BusinessException(
                    gateResult.retryMessage(),
                    HttpStatus.SERVICE_UNAVAILABLE,
                    FailClosedEligibilityGate.ELIGIBILITY_LOOKUP_UNAVAILABLE);
        }
        ScopedEligibilityDecision.CandidateDecision decision = gateResult.decisionFor(normalizedId);
        if (!decision.isVerifiedEligible()) {
            throw new BusinessException(
                    "Selected offer is not eligible for this account and scope",
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    FailClosedEligibilityGate.OFFER_NOT_ELIGIBLE);
        }
        return decision;
    }

    private ScopedEligibilityDecision.ScopedEligibilityResult evaluateFailClosed(
            RecommendationSubject subject,
            ScopedEligibilityDecision.EligibilityScope scope,
            java.util.Collection<String> candidateIds) {
        if (eligibilityGate == null) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility gate is unavailable; please retry");
        }
        ScopedEligibilityDecision.ScopedEligibilityResult result =
                eligibilityGate.evaluate(subject, scope, candidateIds);
        if (result == null) {
            return ScopedEligibilityDecision.ScopedEligibilityResult.retryableUnavailable(
                    "Eligibility gate returned no result; please retry");
        }
        return result;
    }

    private Deal requireDeal(Long dealId) {
        Deal deal = dealRepository.findById(dealId)
                .orElseThrow(() -> new ResourceNotFoundException("Deal", dealId));
        if (deal.isDeleted()) {
            throw new ResourceNotFoundException("Deal", dealId);
        }
        return deal;
    }

    private static RecommendationSubject subjectOf(Deal deal, Organization organization) {
        return new RecommendationSubject(
                deal.getId(),
                organization == null ? null : organization.getId(),
                organization == null ? null : organization.getIndustry(),
                deal.getType());
    }

    private static ScopedEligibilityDecision.EligibilityScope effectiveScope(
            ScopedEligibilityDecision.EligibilityScope scope,
            Organization organization) {
        if (scope != null) {
            return scope;
        }
        String accountId = organization == null || organization.getId() == null
                ? null : String.valueOf(organization.getId());
        return ScopedEligibilityDecision.EligibilityScope.of(accountId, "DIRECT", "RECOMMEND", null);
    }

    private Organization readOrganization(Deal deal) {
        Organization linked = deal.getOrganization();
        if (linked == null || linked.getId() == null) {
            return null;
        }
        return organizationRepository.findById(linked.getId())
                .filter(organization -> !organization.isDeleted())
                .orElse(null);
    }

    private List<Deal> peerWins(Deal deal, Organization organization) {
        if (organization == null || organization.getIndustry() == null || organization.getIndustry().isBlank()) {
            return List.of();
        }
        return evidenceRepository.findPeerWins(
                DealStage.WON,
                organization.getId(),
                deal.getId(),
                organization.getIndustry().trim(),
                PEER_WIN_PAGE);
    }
}
