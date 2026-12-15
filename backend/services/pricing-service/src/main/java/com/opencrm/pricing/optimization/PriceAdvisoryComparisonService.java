package com.opencrm.pricing.optimization;

import com.opencrm.pricing.execution.PricingAuditViews;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.ObserveOnlyMarginFact;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * DRG-440 &amp; DRG-1023 (A6.1 / A6.2) advisory price-comparison coordinator.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>ADR-015 default-off: {@code opencrm.jev.price-optimization.enabled} defaults to {@code false} and no live
 *       external model call is ever made ({@code externalModelCallsMade == false}).</li>
 *   <li>Eligible-current filtering BEFORE ranking: ineligible, expired, retired, or currency-mismatched alternatives
 *       are excluded before any ranking occurs.</li>
 *   <li>Non-authorization invariant: advisory recommendations NEVER authorize a quoted price (e.g. $72) and NEVER
 *       clear {@code MARGIN_BELOW_FLOOR} or {@code DEAL_DESK} approval requirements.</li>
 *   <li>Fail-safe degradation: advisory timeouts, provider failures, and stale revision/digest replays preserve the
 *       exact deterministic calculated price, approval state/tier/reasons, and price guarantee timestamp untouched.</li>
 *   <li>Role-filtered cost redaction: hides unit cost, cost-derived floor price, and margin metrics from callers
 *       without {@code Admin} authority.</li>
 *   <li>Separate comparison revision: running a new comparison allocates {@code baseRevision + 1} without mutating
 *       the base quote revision, price, approval state, or price guarantee.</li>
 * </ul>
 */
@Service
public class PriceAdvisoryComparisonService {

    private final CommercialDiscountAndFloorEvaluator evaluator;
    private final boolean jevAdvisoryEnabled;

    @Autowired
    public PriceAdvisoryComparisonService(
            CommercialDiscountAndFloorEvaluator evaluator,
            @Value("${opencrm.jev.price-optimization.enabled:false}") boolean jevAdvisoryEnabled) {
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.jevAdvisoryEnabled = jevAdvisoryEnabled;
    }

    public boolean isJevAdvisoryEnabled() {
        return jevAdvisoryEnabled;
    }

    /**
     * Evaluates deterministic discount/margin observe-only facts and ranks ONLY eligible current alternatives via the
     * supplied offline/fixture provider. Never makes external network/model calls and never mutates the snapshot.
     */
    public AdvisoryComparisonResult compare(
            DeterministicQuoteSnapshot snapshot,
            List<AlternativeOffer> candidates,
            LocalDate asOfDate,
            Guidance guidanceBand,
            MarginSource marginSource,
            AdvisoryRankingProvider provider) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(asOfDate, "asOfDate");

        ObserveOnlyMarginFact marginFact = evaluator.buildObserveOnlyFact(
                new PeriodEvaluationInput(
                        snapshot.quoteExternalId() + ":rev-" + snapshot.quoteRevision(),
                        snapshot.listUnitPrice(),
                        snapshot.eligibleBaseUnitPrice(),
                        snapshot.calculatedNetUnitPrice(),
                        snapshot.unitCost(),
                        guidanceBand,
                        null,
                        null,
                        Math.max(1, snapshot.quantity())),
                marginSource);

        List<AlternativeOffer> eligibleCurrent = new ArrayList<>();
        List<String> excludedOfferIds = new ArrayList<>();
        if (candidates != null) {
            for (AlternativeOffer candidate : candidates) {
                if (isEligibleCurrent(candidate, snapshot.currency(), asOfDate)) {
                    eligibleCurrent.add(candidate);
                } else if (candidate != null && candidate.offerId() != null) {
                    excludedOfferIds.add(candidate.offerId());
                }
            }
        }

        if (!jevAdvisoryEnabled && provider == null) {
            return preservedResult(
                    snapshot,
                    AdvisoryStatus.DISABLED_BY_POLICY,
                    "ADR-015 advisory optimization is disabled by default",
                    marginFact,
                    List.of(),
                    excludedOfferIds);
        }

        if (eligibleCurrent.isEmpty()) {
            return preservedResult(
                    snapshot,
                    AdvisoryStatus.NO_ELIGIBLE_ALTERNATIVES,
                    "No eligible current alternatives available for ranking",
                    marginFact,
                    List.of(),
                    excludedOfferIds);
        }

        AdvisoryRankingProvider activeProvider = provider != null ? provider : defaultDeterministicOfflineProvider();
        try {
            ProviderRankingOutput output = activeProvider.rank(snapshot, List.copyOf(eligibleCurrent), asOfDate);
            if (output == null) {
                return preservedResult(
                        snapshot,
                        AdvisoryStatus.ADVISORY_UNAVAILABLE,
                        "Advisory provider returned no response",
                        marginFact,
                        List.of(),
                        excludedOfferIds);
            }
            if (output.snapshotQuoteRevision() != snapshot.quoteRevision()
                    || !Objects.equals(output.snapshotCommercialDigest(), snapshot.commercialDigest())) {
                return preservedResult(
                        snapshot,
                        AdvisoryStatus.STALE_ADVISORY_REPLAY,
                        "Rejected stale advisory payload for revision " + output.snapshotQuoteRevision()
                                + " (current revision " + snapshot.quoteRevision() + ")",
                        marginFact,
                        List.of(),
                        excludedOfferIds);
            }
            // Enforce eligible-current boundary even if a fixture provider tries to inject an unapproved offer.
            List<String> eligibleIds = eligibleCurrent.stream().map(AlternativeOffer::offerId).toList();
            List<RankedAlternative> ranked = new ArrayList<>();
            int rank = 1;
            for (AlternativeOffer offer : output.orderedOffers()) {
                if (offer == null || !eligibleIds.contains(offer.offerId())) {
                    continue;
                }
                ranked.add(new RankedAlternative(
                        rank++,
                        offer.offerId(),
                        offer.productExternalId(),
                        offer.currency(),
                        offer.suggestedUnitPrice(),
                        offer.expectedWinRate(),
                        offer.unitCost(),
                        offer.floorPrice(),
                        offer.marginFraction(),
                        true,
                        false,
                        false,
                        false));
            }
            if (ranked.isEmpty()) {
                return preservedResult(
                        snapshot,
                        AdvisoryStatus.NO_ELIGIBLE_ALTERNATIVES,
                        "Provider returned no eligible current alternatives",
                        marginFact,
                        List.of(),
                        excludedOfferIds);
            }
            return new AdvisoryComparisonResult(
                    snapshot.quoteExternalId(),
                    snapshot.quoteRevision(),
                    snapshot.commercialDigest(),
                    AdvisoryStatus.RANKED,
                    output.providerModelId(),
                    null,
                    false,
                    true,
                    false,
                    false,
                    snapshot.calculatedNetUnitPrice(),
                    snapshot.approvalState(),
                    snapshot.approvalTier(),
                    List.copyOf(snapshot.approvalReasons()),
                    snapshot.priceGuaranteeEndsAt(),
                    marginFact,
                    List.copyOf(ranked),
                    List.copyOf(excludedOfferIds),
                    false);
        } catch (AdvisoryTimeoutException timeout) {
            return preservedResult(
                    snapshot,
                    AdvisoryStatus.ADVISORY_TIMEOUT,
                    timeout.getMessage() == null ? "Advisory ranking timed out" : timeout.getMessage(),
                    marginFact,
                    List.of(),
                    excludedOfferIds);
        } catch (RuntimeException ex) {
            return preservedResult(
                    snapshot,
                    AdvisoryStatus.ADVISORY_UNAVAILABLE,
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                    marginFact,
                    List.of(),
                    excludedOfferIds);
        }
    }

    /**
     * Runs a new advisory comparison on a separate revision ({@code baseRevision + 1}) without mutating the base
     * quote revision, calculated price, approval state, or price guarantee (DRG-440 A6.1).
     */
    public SeparateRevisionComparison compareOnSeparateRevision(
            DeterministicQuoteSnapshot baseSnapshot,
            List<AlternativeOffer> newCandidates,
            LocalDate asOfDate,
            Guidance guidanceBand,
            MarginSource marginSource,
            AdvisoryRankingProvider provider) {
        Objects.requireNonNull(baseSnapshot, "baseSnapshot");
        int comparisonRevision = baseSnapshot.quoteRevision() + 1;
        DeterministicQuoteSnapshot comparisonSnapshot = new DeterministicQuoteSnapshot(
                baseSnapshot.quoteExternalId(),
                comparisonRevision,
                baseSnapshot.commercialDigest(),
                baseSnapshot.currency(),
                baseSnapshot.quantity(),
                baseSnapshot.listUnitPrice(),
                baseSnapshot.eligibleBaseUnitPrice(),
                baseSnapshot.calculatedNetUnitPrice(),
                baseSnapshot.unitCost(),
                baseSnapshot.approvalState(),
                baseSnapshot.approvalTier(),
                List.copyOf(baseSnapshot.approvalReasons()),
                baseSnapshot.priceGuaranteeEndsAt());
        AdvisoryComparisonResult comparisonResult = compare(
                comparisonSnapshot, newCandidates, asOfDate, guidanceBand, marginSource, provider);
        return new SeparateRevisionComparison(
                baseSnapshot.quoteRevision(),
                comparisonRevision,
                false,
                baseSnapshot,
                comparisonResult);
    }

    /** Redacts cost and margin fields according to the current SecurityContext caller (Admin sees cost; others do not). */
    public AdvisoryComparisonResult redactForCurrentCaller(AdvisoryComparisonResult result) {
        return redactForRole(result, PricingAuditViews.isAdminCaller());
    }

    /** Redacts unit cost, floor price, and margin metrics for non-Admin callers (DRG-1023 / DRG-440). */
    public AdvisoryComparisonResult redactForRole(AdvisoryComparisonResult result, boolean allowCost) {
        Objects.requireNonNull(result, "result");
        if (allowCost) {
            return result;
        }
        ObserveOnlyMarginFact redactedMargin = result.observeOnlyMarginFact() == null
                ? null
                : evaluator.redactCostForRole(result.observeOnlyMarginFact(), false);
        List<RankedAlternative> redactedAlternatives = result.rankedAlternatives().stream()
                .map(alt -> new RankedAlternative(
                        alt.rank(),
                        alt.offerId(),
                        alt.productExternalId(),
                        alt.currency(),
                        alt.suggestedUnitPrice(),
                        alt.expectedWinRate(),
                        null,
                        null,
                        null,
                        alt.advisoryOnly(),
                        alt.authorizesPrice(),
                        alt.clearsFloorBreach(),
                        alt.clearsApprovalRequirement()))
                .toList();
        return new AdvisoryComparisonResult(
                result.quoteExternalId(),
                result.quoteRevision(),
                result.commercialDigest(),
                result.status(),
                result.providerModelId(),
                result.statusDetail(),
                result.externalModelCallsMade(),
                result.preservesDeterministicPricing(),
                result.authorizesQuotedPrice(),
                result.clearsApprovalRequirement(),
                result.preservedCalculatedNetUnitPrice(),
                result.preservedApprovalState(),
                result.preservedApprovalTier(),
                result.preservedApprovalReasons(),
                result.preservedPriceGuaranteeEndsAt(),
                redactedMargin,
                redactedAlternatives,
                result.excludedOfferIds(),
                true);
    }

    /** Offline deterministic fixture provider ranking eligible offers by win rate descending, then price descending. */
    public static AdvisoryRankingProvider defaultDeterministicOfflineProvider() {
        return (snapshot, eligibleOffers, asOfDate) -> {
            List<AlternativeOffer> sorted = eligibleOffers.stream()
                    .sorted(Comparator
                            .comparing(AlternativeOffer::expectedWinRate, Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparing(AlternativeOffer::suggestedUnitPrice, Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparing(AlternativeOffer::offerId))
                    .toList();
            return new ProviderRankingOutput(
                    "offline-fixture-ranking-v1",
                    snapshot.quoteRevision(),
                    snapshot.commercialDigest(),
                    sorted);
        };
    }

    private static boolean isEligibleCurrent(AlternativeOffer candidate, String quoteCurrency, LocalDate asOfDate) {
        if (candidate == null || !candidate.eligible() || !candidate.current() || candidate.retired()) {
            return false;
        }
        if (quoteCurrency != null && !quoteCurrency.equals(candidate.currency())) {
            return false;
        }
        if (candidate.effectiveFrom() != null && asOfDate.isBefore(candidate.effectiveFrom())) {
            return false;
        }
        return candidate.effectiveTo() == null || !asOfDate.isAfter(candidate.effectiveTo());
    }

    private static AdvisoryComparisonResult preservedResult(
            DeterministicQuoteSnapshot snapshot,
            AdvisoryStatus status,
            String detail,
            ObserveOnlyMarginFact marginFact,
            List<RankedAlternative> ranked,
            List<String> excludedOfferIds) {
        return new AdvisoryComparisonResult(
                snapshot.quoteExternalId(),
                snapshot.quoteRevision(),
                snapshot.commercialDigest(),
                status,
                "none",
                detail,
                false,
                true,
                false,
                false,
                snapshot.calculatedNetUnitPrice(),
                snapshot.approvalState(),
                snapshot.approvalTier(),
                List.copyOf(snapshot.approvalReasons()),
                snapshot.priceGuaranteeEndsAt(),
                marginFact,
                List.copyOf(ranked),
                List.copyOf(excludedOfferIds),
                false);
    }

    public enum AdvisoryStatus {
        RANKED,
        DISABLED_BY_POLICY,
        NO_ELIGIBLE_ALTERNATIVES,
        ADVISORY_TIMEOUT,
        ADVISORY_UNAVAILABLE,
        STALE_ADVISORY_REPLAY
    }

    @FunctionalInterface
    public interface AdvisoryRankingProvider {
        ProviderRankingOutput rank(
                DeterministicQuoteSnapshot snapshot,
                List<AlternativeOffer> eligibleCurrentOffers,
                LocalDate asOfDate);
    }

    public static final class AdvisoryTimeoutException extends RuntimeException {
        public AdvisoryTimeoutException(String message) {
            super(message);
        }
    }

    public record ProviderRankingOutput(
            String providerModelId,
            int snapshotQuoteRevision,
            String snapshotCommercialDigest,
            List<AlternativeOffer> orderedOffers) {
        public ProviderRankingOutput {
            orderedOffers = orderedOffers == null ? List.of() : List.copyOf(orderedOffers);
        }
    }

    public record DeterministicQuoteSnapshot(
            String quoteExternalId,
            int quoteRevision,
            String commercialDigest,
            String currency,
            int quantity,
            BigDecimal listUnitPrice,
            BigDecimal eligibleBaseUnitPrice,
            BigDecimal calculatedNetUnitPrice,
            BigDecimal unitCost,
            String approvalState,
            String approvalTier,
            List<String> approvalReasons,
            Instant priceGuaranteeEndsAt) {
        public DeterministicQuoteSnapshot {
            approvalReasons = approvalReasons == null ? List.of() : List.copyOf(approvalReasons);
        }
    }

    public record AlternativeOffer(
            String offerId,
            String productExternalId,
            String currency,
            BigDecimal suggestedUnitPrice,
            BigDecimal expectedWinRate,
            boolean eligible,
            boolean current,
            boolean retired,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            BigDecimal unitCost,
            BigDecimal floorPrice,
            BigDecimal marginFraction) {
    }

    public record RankedAlternative(
            int rank,
            String offerId,
            String productExternalId,
            String currency,
            BigDecimal suggestedUnitPrice,
            BigDecimal expectedWinRate,
            BigDecimal unitCost,
            BigDecimal floorPrice,
            BigDecimal marginFraction,
            boolean advisoryOnly,
            boolean authorizesPrice,
            boolean clearsFloorBreach,
            boolean clearsApprovalRequirement) {
    }

    public record AdvisoryComparisonResult(
            String quoteExternalId,
            int quoteRevision,
            String commercialDigest,
            AdvisoryStatus status,
            String providerModelId,
            String statusDetail,
            boolean externalModelCallsMade,
            boolean preservesDeterministicPricing,
            boolean authorizesQuotedPrice,
            boolean clearsApprovalRequirement,
            BigDecimal preservedCalculatedNetUnitPrice,
            String preservedApprovalState,
            String preservedApprovalTier,
            List<String> preservedApprovalReasons,
            Instant preservedPriceGuaranteeEndsAt,
            ObserveOnlyMarginFact observeOnlyMarginFact,
            List<RankedAlternative> rankedAlternatives,
            List<String> excludedOfferIds,
            boolean costRedacted) {
    }

    public record SeparateRevisionComparison(
            int baseRevisionNumber,
            int comparisonRevisionNumber,
            boolean mutatedBaseRevision,
            DeterministicQuoteSnapshot untouchedBaseSnapshot,
            AdvisoryComparisonResult comparisonRevisionResult) {
    }
}
