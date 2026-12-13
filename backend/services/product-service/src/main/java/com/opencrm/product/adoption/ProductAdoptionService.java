package com.opencrm.product.adoption;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionEvent;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelRequest;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionFunnelResultDto;
import com.opencrm.product.adoption.AdoptionDtos.AdoptionStage;
import com.opencrm.product.adoption.AdoptionDtos.ProposalAction;
import com.opencrm.product.adoption.AdoptionDtos.RenewalContractImpact;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalRequest;
import com.opencrm.product.adoption.AdoptionDtos.RetirementProposalResultDto;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.security.Caller;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * DRG-1068 (N6.1..N6.2): Measures product adoption across replayed/late-arriving event streams and converts
 * underperforming offer evidence into a single deduplicated human-review proposal ordering upcoming renewals
 * by date and surfacing contested-mapping holds with zero automated migrations or lifecycle state changes.
 */
@Service
public class ProductAdoptionService {

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final ProductAdoptionReviewProposalRepository proposalRepository;
    private final Clock clock;

    @Autowired
    public ProductAdoptionService(ProductAdoptionReviewProposalRepository proposalRepository) {
        this(proposalRepository, Clock.systemUTC());
    }

    ProductAdoptionService(ProductAdoptionReviewProposalRepository proposalRepository, Clock clock) {
        this.proposalRepository = proposalRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * N6.1: Idempotently aggregates replayed and late-arriving adoption events by {@code (stage, sessionKey)},
     * reports dated cohort counts, measures late-arrival lag, and isolates missing-data records into an explicit
     * separate category count without distorting valid funnel ratios.
     */
    @Transactional(readOnly = true)
    public AdoptionFunnelResultDto measureAdoptionFunnel(AdoptionFunnelRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.offerSku())) {
            throw new BusinessException("releaseId and offerSku are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        requireTenant();

        Map<AdoptionStage, Set<String>> uniqueSessionsByStage = new EnumMap<>(AdoptionStage.class);
        for (AdoptionStage stage : AdoptionStage.values()) {
            uniqueSessionsByStage.put(stage, new LinkedHashSet<>());
        }
        Map<String, Set<String>> cohortSessions = new TreeMap<>();
        Map<String, Integer> missingByCategory = new LinkedHashMap<>();
        Set<String> seenMissingEventIds = new LinkedHashSet<>();
        long maxLagSeconds = 0L;

        List<AdoptionEvent> events = request.events() == null ? List.of() : request.events();
        for (AdoptionEvent event : events) {
            if (event == null || event.stage() == null) {
                continue;
            }
            if (event.occurredAt() != null && event.receivedAt() != null
                    && event.receivedAt().isAfter(event.occurredAt())) {
                long lag = Duration.between(event.occurredAt(), event.receivedAt()).getSeconds();
                if (lag > maxLagSeconds) {
                    maxLagSeconds = lag;
                }
            }
            if (!isBlank(event.missingDataCategory()) || isBlank(event.cohortKey())) {
                String dedupMissingKey = !isBlank(event.eventId())
                        ? event.eventId().trim()
                        : event.stage().name() + "|" + event.sessionKey();
                if (seenMissingEventIds.add(dedupMissingKey)) {
                    String cat = isBlank(event.missingDataCategory())
                            ? "MISSING_COHORT" : event.missingDataCategory().trim();
                    missingByCategory.merge(cat, 1, Integer::sum);
                }
                continue;
            }
            if (!isBlank(event.sessionKey())) {
                String session = event.sessionKey().trim();
                uniqueSessionsByStage.get(event.stage()).add(session);
                if (event.stage() == AdoptionStage.START) {
                    cohortSessions.computeIfAbsent(event.cohortKey().trim(), k -> new LinkedHashSet<>()).add(session);
                }
            }
        }

        int starts = uniqueSessionsByStage.get(AdoptionStage.START).size();
        int configs = uniqueSessionsByStage.get(AdoptionStage.CONFIGURE).size();
        int quotes = uniqueSessionsByStage.get(AdoptionStage.QUOTE).size();
        int accepts = uniqueSessionsByStage.get(AdoptionStage.ACCEPT).size();
        int activations = uniqueSessionsByStage.get(AdoptionStage.ACTIVATE).size();

        Map<String, Integer> cohortCounts = new TreeMap<>();
        cohortSessions.forEach((k, v) -> cohortCounts.put(k, v.size()));
        int totalMissing = missingByCategory.values().stream().mapToInt(Integer::intValue).sum();

        return new AdoptionFunnelResultDto(
                request.releaseId().trim(),
                request.offerSku().trim(),
                starts,
                configs,
                quotes,
                accepts,
                activations,
                percentage(accepts, quotes),
                percentage(activations, accepts),
                Map.copyOf(cohortCounts),
                maxLagSeconds,
                totalMissing,
                Map.copyOf(missingByCategory));
    }

    /**
     * N6.2: Creates at most ONE deduplicated human-review proposal ordering all upcoming renewals chronologically
     * by renewal date, surfacing contested-mapping holds explicitly, previewing eligible successors, and asserting
     * zero migration jobs and zero product lifecycle state mutations.
     */
    @Transactional
    public RetirementProposalResultDto proposeRetirementReview(RetirementProposalRequest request) {
        if (request == null || isBlank(request.releaseId()) || isBlank(request.offerSku())
                || request.proposalAction() == null) {
            throw new BusinessException("releaseId, offerSku, and proposalAction are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String releaseId = request.releaseId().trim();
        String offerSku = request.offerSku().trim();
        ProposalAction action = request.proposalAction();
        String dedupKey = releaseId + "|" + offerSku + "|" + action.name();

        List<RenewalContractImpact> orderedRenewals = (request.upcomingRenewals() == null
                ? List.<RenewalContractImpact>of() : request.upcomingRenewals())
                .stream()
                .sorted(Comparator.comparing(RenewalContractImpact::renewalDate)
                        .thenComparing(RenewalContractImpact::contractId))
                .toList();

        List<RenewalContractImpact> contestedHolds = orderedRenewals.stream()
                .filter(RenewalContractImpact::mappingContested)
                .toList();

        List<String> successors = request.eligibleSuccessors() == null
                ? List.of() : List.copyOf(request.eligibleSuccessors());

        Optional<ProductAdoptionReviewProposal> existing = proposalRepository
                .findByTenantIdAndDedupKeyAndDeletedFalse(tenantId, dedupKey);
        if (existing.isPresent()) {
            return new RetirementProposalResultDto(
                    existing.get().getId(),
                    dedupKey,
                    true,
                    action,
                    orderedRenewals,
                    contestedHolds,
                    successors,
                    true,
                    0,
                    false);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("releaseId", releaseId);
        summary.put("offerSku", offerSku);
        summary.put("proposalAction", action.name());
        summary.put("observedAdoptionPercent", request.observedAdoptionPercent());
        summary.put("targetAdoptionPercent", request.targetAdoptionPercent());
        summary.put("orderedRenewalCount", orderedRenewals.size());
        summary.put("contestedHoldCount", contestedHolds.size());
        summary.put("eligibleSuccessors", successors);
        summary.put("generatedAt", clock.instant().toString());

        ProductAdoptionReviewProposal entity = ProductAdoptionReviewProposal.builder()
                .tenantId(tenantId)
                .releaseId(releaseId)
                .offerSku(offerSku)
                .proposalAction(action.name())
                .dedupKey(dedupKey)
                .summaryJson(CANONICAL.writeValueAsString(summary))
                .renewalContractCount(orderedRenewals.size())
                .contestedHoldCount(contestedHolds.size())
                .status("OPEN")
                .build();
        entity.setCreatedBy(currentActorId());
        ProductAdoptionReviewProposal saved = proposalRepository.save(entity);

        return new RetirementProposalResultDto(
                saved.getId(),
                dedupKey,
                false,
                action,
                orderedRenewals,
                contestedHolds,
                successors,
                true,
                0,
                false);
    }

    private static BigDecimal percentage(int numerator, int denominator) {
        if (denominator <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(numerator)
                .multiply(ONE_HUNDRED)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static String requireTenant() {
        String tenantId = ProductTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static String currentActorId() {
        return SecurityUtils.getCurrentCaller()
                .map(Caller::actorId)
                .filter(id -> !id.isBlank())
                .orElse("service:product-service");
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
