package com.opencrm.pricing.optimization;

import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.customer.CustomerSegment;
import com.opencrm.pricing.execution.PricingAuditLog;
import com.opencrm.pricing.execution.PricingAuditLogRepository;
import com.opencrm.pricing.execution.PricingAuditViews;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.guidance.GuidanceBandDto;
import com.opencrm.pricing.guidance.GuidanceBandResolution;
import com.opencrm.pricing.guidance.GuidanceBandService;
import com.opencrm.pricing.lines.PriceLinesCurrencyCheck;
import com.opencrm.pricing.optimization.EligibleOfferCatalog.CatalogOffer;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.HardLimits;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.ObserveOnlyMarginFact;
import com.opencrm.pricing.procedure.CommercialDiscountAndFloorEvaluator.PeriodEvaluationInput;
import com.opencrm.pricing.procedure.LineInputs.Guidance;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingLineResult;
import com.opencrm.pricing.waterfall.PricingResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * DRG-440 &amp; DRG-1023 (A6.1 / A6.2) server-authoritative advisory price-comparison coordinator.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Server-known trusted state ONLY: resolves deterministic pricing via read-only
 *       {@link PricingExecutionService#simulate}, per-line cost basis, guidance bands, server policy hard limits
 *       ({@link ComparisonPolicyProvider}), and server quote revision/guarantee ({@link QuoteCommercialStateLookup})
 *       — never trusting caller hard limits, caller revision numbers, or fabricated price guarantees.</li>
 *   <li>Per-line SKU binding: every line is evaluated independently and every candidate {@link CatalogOffer} is
 *       bound strictly to its actual SKU/line(s) — never falling back to line 0.</li>
 *   <li>Production server-generated current alternatives: when no custom catalog bean overrides it, generates
 *       immutable versioned alternatives from server-resolved guidance bands and Finance cost basis, failing closed
 *       with {@link AdvisoryStatus#INSUFFICIENT_EVIDENCE} when authoritative evidence is missing or placeholder.</li>
 *   <li>Strict ADR-015 gate ({@code opencrm.jev.price-optimization.enabled:false}) cannot be bypassed; zero live
 *       model calls ({@code externalModelCallsMade == false}).</li>
 *   <li>Canonical values ONLY: provider price tampering (e.g. $72 under an eligible $80 offer ID) is rejected/ignored
 *       and ONLY canonical immutable catalog values are returned.</li>
 *   <li>Anti-stale digest binds quote identity, revision, per-line amounts, server hard limits, approvals, guarantee,
 *       and validated offer versions/prices.</li>
 *   <li>Role visibility derived solely from {@link PricingAuditViews#isAdminCaller()} (no caller boolean).</li>
 * </ul>
 */
@Service
public class PriceAdvisoryComparisonService {

    static final String CURRENCY_MISMATCH = "PRICE_OPTIMIZATION_CURRENCY_MISMATCH";
    private static final int UNIT_PRICE_SCALE = 6;
    private static final int RATIO_SCALE = 4;

    private final PricingExecutionService pricingExecutionService;
    private final CustomerRepository customerRepository;
    private final GuidanceBandService guidanceBandService;
    private final CostBasisLookup costBasisLookup;
    private final ContractedPriceLookup contractedPriceLookup;
    private final CommercialDiscountAndFloorEvaluator evaluator;
    private final MarginSource marginSource;
    private final EligibleOfferCatalog offerCatalog;
    private final ComparisonPolicyProvider policyProvider;
    private final QuoteCommercialStateLookup quoteStateLookup;
    private final AdvisoryRankingProvider rankingProvider;
    private final Clock clock;
    private final boolean jevAdvisoryEnabled;

    @Autowired
    public PriceAdvisoryComparisonService(
            PricingExecutionService pricingExecutionService,
            CustomerRepository customerRepository,
            GuidanceBandService guidanceBandService,
            CostBasisLookup costBasisLookup,
            ContractedPriceLookup contractedPriceLookup,
            CommercialDiscountAndFloorEvaluator evaluator,
            MarginProperties marginProperties,
            PricingAuditLogRepository auditLogRepository,
            ObjectProvider<EligibleOfferCatalog> offerCatalogProvider,
            ObjectProvider<ComparisonPolicyProvider> policyProvider,
            ObjectProvider<QuoteCommercialStateLookup> quoteStateLookupProvider,
            ObjectProvider<AdvisoryRankingProvider> rankingProvider,
            Clock clock,
            @Value("${opencrm.jev.price-optimization.enabled:false}") boolean jevAdvisoryEnabled) {
        this(
                pricingExecutionService,
                customerRepository,
                guidanceBandService,
                costBasisLookup,
                contractedPriceLookup,
                evaluator,
                marginProperties == null ? MarginSource.PLACEHOLDER : marginProperties.getSource(),
                offerCatalogProvider == null ? null : offerCatalogProvider.getIfAvailable(),
                policyProvider == null ? ComparisonPolicyProvider.none()
                        : policyProvider.getIfAvailable(ComparisonPolicyProvider::none),
                quoteStateLookupProvider == null ? auditBackedQuoteState(auditLogRepository)
                        : quoteStateLookupProvider.getIfAvailable(() -> auditBackedQuoteState(auditLogRepository)),
                rankingProvider == null ? defaultDeterministicOfflineProvider()
                        : rankingProvider.getIfAvailable(PriceAdvisoryComparisonService::defaultDeterministicOfflineProvider),
                clock,
                jevAdvisoryEnabled);
    }

    /** Direct constructor for deterministic unit/slice tests using offline fixtures — never bypasses ADR-015. */
    public PriceAdvisoryComparisonService(
            PricingExecutionService pricingExecutionService,
            CustomerRepository customerRepository,
            GuidanceBandService guidanceBandService,
            CostBasisLookup costBasisLookup,
            ContractedPriceLookup contractedPriceLookup,
            CommercialDiscountAndFloorEvaluator evaluator,
            MarginSource marginSource,
            EligibleOfferCatalog offerCatalog,
            ComparisonPolicyProvider policyProvider,
            QuoteCommercialStateLookup quoteStateLookup,
            AdvisoryRankingProvider rankingProvider,
            Clock clock,
            boolean jevAdvisoryEnabled) {
        this.pricingExecutionService = Objects.requireNonNull(pricingExecutionService, "pricingExecutionService");
        this.customerRepository = Objects.requireNonNull(customerRepository, "customerRepository");
        this.guidanceBandService = Objects.requireNonNull(guidanceBandService, "guidanceBandService");
        this.costBasisLookup = Objects.requireNonNull(costBasisLookup, "costBasisLookup");
        this.contractedPriceLookup = Objects.requireNonNull(contractedPriceLookup, "contractedPriceLookup");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.marginSource = marginSource == null ? MarginSource.PLACEHOLDER : marginSource;
        this.offerCatalog = offerCatalog;
        this.policyProvider = policyProvider == null ? ComparisonPolicyProvider.none() : policyProvider;
        this.quoteStateLookup = quoteStateLookup == null ? QuoteCommercialStateLookup.unrecorded() : quoteStateLookup;
        this.rankingProvider = rankingProvider == null ? defaultDeterministicOfflineProvider() : rankingProvider;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.jevAdvisoryEnabled = jevAdvisoryEnabled;
    }

    public boolean isJevAdvisoryEnabled() {
        return jevAdvisoryEnabled;
    }

    public AdvisoryComparisonResult compare(AdvisoryComparisonRequest request) {
        Objects.requireNonNull(request, "request");
        TrustedQuoteMetadata quoteMeta = resolveQuoteMetadata(request);
        return executeComparison(request, quoteMeta.revisionNumber(), quoteMeta.priceGuaranteeEndsAt());
    }

    public SeparateRevisionComparison compareOnSeparateRevision(AdvisoryComparisonRequest request) {
        Objects.requireNonNull(request, "request");
        TrustedQuoteMetadata quoteMeta = resolveQuoteMetadata(request);
        int baseRevision = quoteMeta.revisionNumber();
        int comparisonRevision = baseRevision + 1;
        TrustedPricingState baseState = resolveServerPricingState(request, baseRevision, quoteMeta.priceGuaranteeEndsAt());
        AdvisoryComparisonResult comparisonResult = executeComparison(
                request, comparisonRevision, quoteMeta.priceGuaranteeEndsAt());
        return new SeparateRevisionComparison(
                baseRevision,
                comparisonRevision,
                false,
                toPublicBaseSummary(baseState, PricingAuditViews.isAdminCaller()),
                comparisonResult);
    }

    private AdvisoryComparisonResult executeComparison(
            AdvisoryComparisonRequest request, int quoteRevision, Instant priceGuaranteeEndsAt) {
        boolean isAdmin = PricingAuditViews.isAdminCaller();
        TrustedPricingState state = resolveServerPricingState(request, quoteRevision, priceGuaranteeEndsAt);

        // Resolve immutable versioned offers from explicit catalog or production server-generated guidance bands.
        List<CatalogOffer> rawOffers = resolveCandidateOffers(request, state);

        Map<OfferKey, ValidatedOffer> validatedByKey = new LinkedHashMap<>();
        List<ExcludedOffer> excludedOffers = new ArrayList<>();
        boolean anyOfferInsufficientEvidence = false;
        for (CatalogOffer offer : rawOffers) {
            if (offer == null) {
                continue;
            }
            ValidationDecision decision = validateOfferForActualLines(offer, state, request);
            if (decision.eligible()) {
                validatedByKey.put(new OfferKey(offer.offerId(), offer.offerVersion()),
                        new ValidatedOffer(offer, decision.boundLine(), decision.bc04Signals()));
            } else {
                if (decision.insufficientEvidence()) {
                    anyOfferInsufficientEvidence = true;
                }
                excludedOffers.add(new ExcludedOffer(
                        offer.offerId(),
                        offer.offerVersion(),
                        isAdmin ? decision.reasonCode() : PricingAuditViews.sanitizeReasonForNonAdmin(decision.reasonCode())));
            }
        }

        // Bind identity, revision, per-line prices, server hard limits, approvals, guarantee, AND validated offers!
        String boundDigest = computeBoundCommercialDigest(request, state, validatedByKey.values());

        if (!jevAdvisoryEnabled) {
            return preservedResult(
                    state,
                    boundDigest,
                    AdvisoryStatus.DISABLED_BY_POLICY,
                    "ADR-015 advisory optimization is disabled by default",
                    List.of(),
                    excludedOffers,
                    0,
                    isAdmin);
        }

        if (validatedByKey.isEmpty()) {
            boolean insufficient = anyOfferInsufficientEvidence || hasMissingEvidenceForAllLines(state);
            return preservedResult(
                    state,
                    boundDigest,
                    insufficient ? AdvisoryStatus.INSUFFICIENT_EVIDENCE : AdvisoryStatus.NO_ELIGIBLE_ALTERNATIVES,
                    insufficient ? "Insufficient authoritative server evidence to validate alternatives"
                            : "No eligible current policy-compliant alternatives available",
                    List.of(),
                    excludedOffers,
                    0,
                    isAdmin);
        }

        List<CatalogOffer> immutableEligible = validatedByKey.values().stream()
                .map(ValidatedOffer::offer)
                .toList();

        try {
            ProviderRankingOutput output = rankingProvider.rank(new ProviderRankingInput(
                    state.quoteExternalId(),
                    state.quoteRevision(),
                    boundDigest,
                    request.pricingDate(),
                    request.currency(),
                    immutableEligible));

            if (output == null) {
                return preservedResult(state, boundDigest, AdvisoryStatus.ADVISORY_UNAVAILABLE,
                        "Advisory ranking provider returned no response", List.of(), excludedOffers, 0, isAdmin);
            }

            if (output.snapshotQuoteRevision() != state.quoteRevision()
                    || !Objects.equals(output.snapshotCommercialDigest(), boundDigest)) {
                return preservedResult(state, boundDigest, AdvisoryStatus.STALE_ADVISORY_REPLAY,
                        "Rejected stale advisory payload for revision " + output.snapshotQuoteRevision(),
                        List.of(), excludedOffers, 0, isAdmin);
            }

            List<RankedAlternative> ranked = new ArrayList<>();
            Set<String> seenOfferIds = new HashSet<>();
            int tamperedPricesIgnored = 0;
            int rank = 1;
            for (ProviderOfferRanking entry : output.rankings()) {
                if (entry == null || entry.offerId() == null) {
                    continue;
                }
                ValidatedOffer validated = resolveValidatedOffer(entry, validatedByKey);
                if (validated == null) {
                    continue;
                }
                CatalogOffer canonical = validated.offer();
                if (!seenOfferIds.add(canonical.offerId())) {
                    continue;
                }
                LineCommercialState line = validated.boundLine();
                boolean priceMismatch = entry.providerReportedPrice() != null
                        && entry.providerReportedPrice().compareTo(canonical.canonicalUnitPrice()) != 0;
                if (priceMismatch) {
                    tamperedPricesIgnored++;
                }
                BigDecimal netDelta = canonical.canonicalUnitPrice().subtract(line.calculatedNetUnitPrice());
                BigDecimal offerMargin = computeMarginIfAuthoritative(canonical.canonicalUnitPrice(), line);
                BigDecimal marginImpact = (offerMargin != null && line.rawMarginPct() != null)
                        ? offerMargin.subtract(line.rawMarginPct()) : null;
                List<String> safeSignals = isAdmin
                        ? validated.bc04Signals()
                        : validated.bc04Signals().stream()
                                .map(PricingAuditViews::sanitizeReasonForNonAdmin)
                                .filter(Objects::nonNull)
                                .distinct()
                                .toList();
                ranked.add(new RankedAlternative(
                        rank++,
                        line.lineIndex(),
                        canonical.offerId(),
                        canonical.offerVersion(),
                        canonical.productExternalId(),
                        canonical.currency(),
                        canonical.canonicalUnitPrice(),
                        netDelta,
                        entry.expectedWinRate(),
                        isAdmin ? line.unitCost() : null,
                        isAdmin ? line.costDerivedFloorPrice() : null,
                        isAdmin ? offerMargin : null,
                        isAdmin ? marginImpact : null,
                        safeSignals,
                        validated.bc04Signals().isEmpty() ? "LOW" : "MEDIUM",
                        priceMismatch,
                        true,
                        true,
                        false,
                        false,
                        false));
            }

            if (ranked.isEmpty()) {
                return preservedResult(state, boundDigest, AdvisoryStatus.NO_ELIGIBLE_ALTERNATIVES,
                        "Ranking returned no independently validated eligible alternatives",
                        List.of(), excludedOffers, tamperedPricesIgnored, isAdmin);
            }

            return new AdvisoryComparisonResult(
                    state.quoteExternalId(),
                    state.quoteRevision(),
                    boundDigest,
                    AdvisoryStatus.RANKED,
                    output.providerModelId(),
                    null,
                    false,
                    true,
                    true,
                    false,
                    false,
                    CommercialDiscountAndFloorEvaluator.APPROVAL_AUTHORITY_OWNER,
                    state.primaryCalculatedNetUnitPrice(),
                    state.approvalState(),
                    state.approvalTier(),
                    sanitizeReasons(state.approvalReasons(), isAdmin),
                    state.priceGuaranteeEndsAt(),
                    state.lineMarginFacts().get(0),
                    state.lineMarginFacts(),
                    List.copyOf(ranked),
                    List.copyOf(excludedOffers),
                    tamperedPricesIgnored,
                    true,
                    !isAdmin);
        } catch (AdvisoryTimeoutException timeout) {
            return preservedResult(state, boundDigest, AdvisoryStatus.ADVISORY_TIMEOUT,
                    "Advisory ranking timed out", List.of(), excludedOffers, 0, isAdmin);
        } catch (RuntimeException ex) {
            return preservedResult(state, boundDigest, AdvisoryStatus.ADVISORY_UNAVAILABLE,
                    "Advisory ranking unavailable", List.of(), excludedOffers, 0, isAdmin);
        }
    }

    private TrustedQuoteMetadata resolveQuoteMetadata(AdvisoryComparisonRequest request) {
        if (request.quoteExternalId() == null || request.quoteExternalId().isBlank()) {
            return new TrustedQuoteMetadata(1, null);
        }
        TrustedQuoteMetadata meta = quoteStateLookup.find(request.quoteExternalId(), request.customerExternalId());
        if (meta == null || meta.revisionNumber() < 1) {
            return new TrustedQuoteMetadata(1, null);
        }
        return meta;
    }

    private TrustedPricingState resolveServerPricingState(
            AdvisoryComparisonRequest request, int quoteRevision, Instant priceGuaranteeEndsAt) {
        PricingResult priced = pricingExecutionService.simulate(
                toPricingContext(request),
                PriceLinesCurrencyCheck.requiring(
                        request.currency(),
                        request.lines().stream().map(PriceOptimizationRequest.Line::productExternalId).toList(),
                        CURRENCY_MISMATCH));
        Customer customer = customerRepository.findByExternalIdAndDeletedFalse(request.customerExternalId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Customer with external ID: " + request.customerExternalId()));

        LocalDate today = LocalDate.now(clock);
        String quoteId = request.quoteExternalId() == null || request.quoteExternalId().isBlank()
                ? "SIM-" + request.customerExternalId()
                : request.quoteExternalId();

        List<LineCommercialState> lineStates = new ArrayList<>();
        List<ObserveOnlyMarginFact> marginFacts = new ArrayList<>();
        for (int i = 0; i < priced.getLineResults().size(); i++) {
            PricingLineResult line = priced.getLineResults().get(i);
            int qty = line.getQuantity() == null || line.getQuantity() <= 0 ? 1 : line.getQuantity();
            BigDecimal listUnit = line.getListPrice();
            BigDecimal netUnit = line.getFinalPrice()
                    .divide(BigDecimal.valueOf(qty), UNIT_PRICE_SCALE, RoundingMode.HALF_UP)
                    .stripTrailingZeros();
            if (netUnit.scale() < 2) {
                netUnit = netUnit.setScale(2, RoundingMode.HALF_UP);
            }

            var contracted = contractedPriceLookup.find(
                    request.customerExternalId(), line.getProductExternalId(), request.currency(), request.pricingDate());
            BigDecimal eligibleBase = contracted.map(c -> c.unitPrice()).orElse(listUnit);

            BigDecimal unitCost = null;
            if (marginSource == MarginSource.COST_BASIS) {
                Optional<UnitCost> costEvidence = costBasisLookup.find(line.getProductExternalId(), today);
                if (costEvidence.isPresent()
                        && request.currency().equals(costEvidence.get().currency())
                        && costEvidence.get().unitCost() != null) {
                    unitCost = costEvidence.get().unitCost();
                }
            }

            GuidanceBandDto bandDto = null;
            Guidance guidance = null;
            if (customer.getSegment() != null) {
                GuidanceBandResolution bandRes = guidanceBandService.getGuidanceBand(
                        customer.getSegment(), line.getProductExternalId(), BigDecimal.valueOf(qty), request.pricingDate());
                if (bandRes != null && bandRes.found() && bandRes.band() != null) {
                    bandDto = bandRes.band();
                    guidance = new Guidance(
                            bandDto.getFloorPct(), bandDto.getTargetPct(), bandDto.getCeilingPct(),
                            bandDto.getBandSetVersion());
                }
            }

            // Server-owned policy hard limits ONLY (never caller-supplied, never invented!).
            HardLimits serverHardLimits = policyProvider.resolve(
                    request.customerExternalId(),
                    customer.getSegment(),
                    line.getProductExternalId(),
                    request.currency(),
                    request.pricingDate()).orElse(null);

            PeriodEvaluationInput periodInput = new PeriodEvaluationInput(
                    quoteId + ":rev-" + quoteRevision + ":line-" + i,
                    listUnit,
                    eligibleBase,
                    netUnit,
                    unitCost,
                    guidance,
                    serverHardLimits == null ? null : serverHardLimits.absolutePriceFloor(),
                    serverHardLimits == null ? null : serverHardLimits.absolutePriceCeiling(),
                    qty);

            ObserveOnlyMarginFact marginFact = evaluator.buildObserveOnlyFact(periodInput, marginSource, serverHardLimits);
            BigDecimal rawMarginPct = (marginSource == MarginSource.COST_BASIS && unitCost != null && netUnit.signum() > 0)
                    ? netUnit.subtract(unitCost).divide(netUnit, RATIO_SCALE, RoundingMode.HALF_UP) : null;

            BigDecimal floorPrice = null;
            if (marginSource == MarginSource.COST_BASIS && unitCost != null
                    && serverHardLimits != null && serverHardLimits.absoluteMarginMinPct() != null
                    && serverHardLimits.absoluteMarginMinPct().compareTo(BigDecimal.ONE) < 0) {
                floorPrice = unitCost.divide(
                        BigDecimal.ONE.subtract(serverHardLimits.absoluteMarginMinPct()), 2, RoundingMode.CEILING);
            }

            lineStates.add(new LineCommercialState(
                    i, line.getProductExternalId(), qty, listUnit, eligibleBase, netUnit, unitCost,
                    rawMarginPct, floorPrice, bandDto, guidance, serverHardLimits, marginFact));
            marginFacts.add(marginFact);
        }

        return new TrustedPricingState(
                quoteId,
                quoteRevision,
                customer,
                List.copyOf(lineStates),
                List.copyOf(marginFacts),
                priced.getApprovalState(),
                priced.getApprovalTier(),
                priced.getExplanationCodes() == null ? List.of() : List.copyOf(priced.getExplanationCodes()),
                priceGuaranteeEndsAt);
    }

    /**
     * Resolves immutable versioned offers: uses injected {@link EligibleOfferCatalog} when present, or generates
     * real server-authorized current alternatives per line from {@link GuidanceBandService} + {@link CostBasisLookup}
     * (floor &amp; target points, pinned to {@code bandSetVersion}) when Finance cost basis is active and present.
     */
    private List<CatalogOffer> resolveCandidateOffers(AdvisoryComparisonRequest request, TrustedPricingState state) {
        if (offerCatalog != null) {
            List<String> skus = state.lines().stream().map(LineCommercialState::productExternalId).toList();
            List<CatalogOffer> fromCatalog = offerCatalog.findOffers(
                    request.customerExternalId(), state.customer().getSegment(), skus, request.currency(), request.pricingDate());
            return fromCatalog == null ? List.of() : fromCatalog;
        }
        // Production server-generated alternatives from authoritative Finance cost + GuidanceBand per line.
        if (marginSource != MarginSource.COST_BASIS) {
            return List.of();
        }
        List<CatalogOffer> generated = new ArrayList<>();
        for (LineCommercialState line : state.lines()) {
            if (line.unitCost() == null || line.guidanceBandDto() == null) {
                continue;
            }
            GuidanceBandDto band = line.guidanceBandDto();
            String version = band.getBandSetVersion() == null ? "band-v1" : band.getBandSetVersion();
            if (band.getTargetPct() != null && band.getTargetPct().compareTo(BigDecimal.ONE) < 0) {
                BigDecimal targetPrice = line.unitCost()
                        .divide(BigDecimal.ONE.subtract(band.getTargetPct()), 2, RoundingMode.CEILING);
                generated.add(new CatalogOffer(
                        "GUIDANCE-TARGET-" + line.productExternalId(), version, line.productExternalId(),
                        request.currency(), targetPrice, state.customer().getSegment(),
                        true, false, band.getEffectiveFrom(), band.getEffectiveTo()));
            }
            if (band.getFloorPct() != null && band.getFloorPct().compareTo(BigDecimal.ONE) < 0) {
                BigDecimal floorPrice = line.unitCost()
                        .divide(BigDecimal.ONE.subtract(band.getFloorPct()), 2, RoundingMode.CEILING);
                generated.add(new CatalogOffer(
                        "GUIDANCE-FLOOR-" + line.productExternalId(), version, line.productExternalId(),
                        request.currency(), floorPrice, state.customer().getSegment(),
                        true, false, band.getEffectiveFrom(), band.getEffectiveTo()));
            }
        }
        return List.copyOf(generated);
    }

    /** Binds each offer strictly to the actual quote line(s) matching its SKU — NEVER falls back to line 0. */
    private ValidationDecision validateOfferForActualLines(
            CatalogOffer offer, TrustedPricingState state, AdvisoryComparisonRequest request) {
        if (!offer.active() || offer.retired()) {
            return ValidationDecision.excluded("OFFER_INACTIVE_OR_RETIRED", false);
        }
        if (offer.offerVersion().isBlank() || offer.canonicalUnitPrice().signum() <= 0) {
            return ValidationDecision.excluded("OFFER_INVALID_CANONICAL_VERSION", false);
        }
        if (!request.currency().equals(offer.currency())) {
            return ValidationDecision.excluded("OFFER_CURRENCY_MISMATCH", false);
        }
        if (offer.effectiveFrom() != null && request.pricingDate().isBefore(offer.effectiveFrom())) {
            return ValidationDecision.excluded("OFFER_NOT_YET_EFFECTIVE", false);
        }
        if (offer.effectiveTo() != null && request.pricingDate().isAfter(offer.effectiveTo())) {
            return ValidationDecision.excluded("OFFER_EXPIRED", false);
        }
        if (offer.requiredSegment() != null && offer.requiredSegment() != state.customer().getSegment()) {
            return ValidationDecision.excluded("OFFER_SEGMENT_INELIGIBLE", false);
        }

        List<LineCommercialState> matchingLines = state.lines().stream()
                .filter(l -> l.productExternalId().equals(offer.productExternalId()))
                .toList();
        if (matchingLines.isEmpty()) {
            return ValidationDecision.excluded("OFFER_SKU_NOT_ON_QUOTE", false);
        }

        // Validate against EVERY matching line's actual cost, list/eligible base, and server hard limits.
        List<String> combinedSignals = new ArrayList<>();
        for (LineCommercialState line : matchingLines) {
            HardLimits limits = line.serverHardLimits();
            if (limits == null) {
                return ValidationDecision.excluded("SERVER_HARD_LIMIT_POLICY_MISSING", true);
            }
            if (limits.absolutePriceFloor() != null
                    && offer.canonicalUnitPrice().compareTo(limits.absolutePriceFloor()) < 0) {
                return ValidationDecision.excluded("OFFER_BELOW_ABSOLUTE_PRICE_FLOOR", false);
            }
            if (limits.absolutePriceCeiling() != null
                    && offer.canonicalUnitPrice().compareTo(limits.absolutePriceCeiling()) > 0) {
                return ValidationDecision.excluded("OFFER_ABOVE_ABSOLUTE_PRICE_CEILING", false);
            }
            if (limits.absoluteMarginMinPct() != null) {
                if (marginSource != MarginSource.COST_BASIS || line.unitCost() == null) {
                    return ValidationDecision.excluded("OFFER_MARGIN_FLOOR_UNPROVEN", true);
                }
                if (CommercialDiscountAndFloorEvaluator.isBelowMarginPct(
                        offer.canonicalUnitPrice(), line.unitCost(), limits.absoluteMarginMinPct())) {
                    return ValidationDecision.excluded("OFFER_BELOW_ABSOLUTE_MARGIN_FLOOR", false);
                }
            }
            if (limits.maxTotalDiscountPct() != null && line.listUnitPrice() != null
                    && line.listUnitPrice().signum() > 0) {
                var bd = evaluator.computeDiscountBreakdown(
                        line.listUnitPrice(), line.eligibleBaseUnitPrice(), offer.canonicalUnitPrice());
                if (bd.totalReductionApplicable()
                        && bd.totalReductionFromListPct().compareTo(limits.maxTotalDiscountPct()) > 0) {
                    return ValidationDecision.excluded("OFFER_EXCEEDS_MAX_TOTAL_DISCOUNT", false);
                }
            }
            if (limits.maxDiscretionaryDiscountPct() != null && line.eligibleBaseUnitPrice() != null
                    && line.eligibleBaseUnitPrice().signum() > 0) {
                var bd = evaluator.computeDiscountBreakdown(
                        line.listUnitPrice(), line.eligibleBaseUnitPrice(), offer.canonicalUnitPrice());
                if (bd.discretionaryApplicable()
                        && bd.discretionaryDiscountPct().compareTo(limits.maxDiscretionaryDiscountPct()) > 0) {
                    return ValidationDecision.excluded("OFFER_EXCEEDS_MAX_DISCRETIONARY_DISCOUNT", false);
                }
            }
            ObserveOnlyMarginFact offerFact = evaluator.buildObserveOnlyFact(
                    new PeriodEvaluationInput(
                            "offer:" + offer.offerId() + "@" + offer.offerVersion() + ":line-" + line.lineIndex(),
                            line.listUnitPrice(),
                            line.eligibleBaseUnitPrice(),
                            offer.canonicalUnitPrice(),
                            line.unitCost(),
                            line.guidance(),
                            limits.absolutePriceFloor(),
                            limits.absolutePriceCeiling(),
                            line.quantity()),
                    marginSource,
                    limits);
            for (String sig : offerFact.bc04FactSignals()) {
                if (!combinedSignals.contains(sig)) {
                    combinedSignals.add(sig);
                }
            }
        }
        return ValidationDecision.accepted(matchingLines.get(0), List.copyOf(combinedSignals));
    }

    private static boolean hasMissingEvidenceForAllLines(TrustedPricingState state) {
        return state.lines().stream().allMatch(l ->
                l.serverHardLimits() == null || marginEvidenceMissing(l));
    }

    private static boolean marginEvidenceMissing(LineCommercialState line) {
        return line.serverHardLimits() != null
                && line.serverHardLimits().absoluteMarginMinPct() != null
                && line.unitCost() == null;
    }

    private static ValidatedOffer resolveValidatedOffer(
            ProviderOfferRanking entry, Map<OfferKey, ValidatedOffer> validatedByKey) {
        if (entry.offerVersion() != null && !entry.offerVersion().isBlank()) {
            return validatedByKey.get(new OfferKey(entry.offerId(), entry.offerVersion()));
        }
        List<ValidatedOffer> matches = validatedByKey.values().stream()
                .filter(v -> v.offer().offerId().equals(entry.offerId()))
                .toList();
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private BigDecimal computeMarginIfAuthoritative(BigDecimal unitPrice, LineCommercialState line) {
        if (marginSource != MarginSource.COST_BASIS || line.unitCost() == null
                || unitPrice == null || unitPrice.signum() <= 0) {
            return null;
        }
        return unitPrice.subtract(line.unitCost()).divide(unitPrice, RATIO_SCALE, RoundingMode.HALF_UP);
    }

    private static List<String> sanitizeReasons(List<String> reasons, boolean isAdmin) {
        if (reasons == null || reasons.isEmpty()) {
            return List.of();
        }
        if (isAdmin) {
            return List.copyOf(reasons);
        }
        return reasons.stream()
                .map(PricingAuditViews::sanitizeReasonForNonAdmin)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    private static AdvisoryComparisonResult preservedResult(
            TrustedPricingState state,
            String boundDigest,
            AdvisoryStatus status,
            String safeDetail,
            List<RankedAlternative> ranked,
            List<ExcludedOffer> excludedOffers,
            int tamperedPricesIgnored,
            boolean isAdmin) {
        return new AdvisoryComparisonResult(
                state.quoteExternalId(),
                state.quoteRevision(),
                boundDigest,
                status,
                "none",
                safeDetail,
                false,
                true,
                true,
                false,
                false,
                CommercialDiscountAndFloorEvaluator.APPROVAL_AUTHORITY_OWNER,
                state.primaryCalculatedNetUnitPrice(),
                state.approvalState(),
                state.approvalTier(),
                sanitizeReasons(state.approvalReasons(), isAdmin),
                state.priceGuaranteeEndsAt(),
                state.lineMarginFacts().get(0),
                state.lineMarginFacts(),
                List.copyOf(ranked),
                List.copyOf(excludedOffers),
                tamperedPricesIgnored,
                true,
                !isAdmin);
    }

    private static BaseRevisionSummary toPublicBaseSummary(TrustedPricingState state, boolean isAdmin) {
        return new BaseRevisionSummary(
                state.quoteExternalId(),
                state.quoteRevision(),
                computeBoundCommercialDigest(null, state, List.of()),
                state.primaryCalculatedNetUnitPrice(),
                state.approvalState(),
                state.approvalTier(),
                sanitizeReasons(state.approvalReasons(), isAdmin),
                state.priceGuaranteeEndsAt());
    }

    private static PricingContext toPricingContext(AdvisoryComparisonRequest request) {
        return PricingContext.builder()
                .customerExternalId(request.customerExternalId())
                .quoteExternalId(request.quoteExternalId())
                .region(request.region())
                .currency(request.currency())
                .durationInMonths(request.durationInMonths())
                .pricingDate(request.pricingDate())
                .subscriptionType(request.subscriptionType())
                .lineItems(request.lines().stream()
                        .map(line -> PricingLineRequest.builder()
                                .productExternalId(line.productExternalId())
                                .quantity(line.quantity())
                                .lineItemType(line.lineItemType())
                                .billingFrequency(line.billingFrequency())
                                .build())
                        .toList())
                .build();
    }

    /**
     * Binds quote identity, server revision, per-line amounts, server hard limits, approvals, price guarantee, and
     * validated canonical offer versions/prices so ANY change invalidates stale advisory payloads.
     */
    private static String computeBoundCommercialDigest(
            AdvisoryComparisonRequest request,
            TrustedPricingState state,
            Iterable<ValidatedOffer> validatedOffers) {
        StringBuilder sb = new StringBuilder();
        sb.append("q=").append(state.quoteExternalId())
                .append("|cust=").append(state.customer().getExternalId())
                .append("|seg=").append(state.customer().getSegment())
                .append("|rev=").append(state.quoteRevision())
                .append("|app=").append(state.approvalState()).append(':').append(state.approvalTier())
                .append(':').append(String.join(",", state.approvalReasons()))
                .append("|guar=").append(state.priceGuaranteeEndsAt() == null ? "NONE" : state.priceGuaranteeEndsAt());
        if (request != null) {
            sb.append("|ccy=").append(request.currency())
                    .append("|reg=").append(request.region())
                    .append("|dt=").append(request.pricingDate())
                    .append("|dur=").append(request.durationInMonths());
        }
        for (LineCommercialState line : state.lines()) {
            sb.append("|L").append(line.lineIndex())
                    .append(':').append(line.productExternalId())
                    .append(':').append(line.quantity())
                    .append(':').append(line.listUnitPrice())
                    .append(':').append(line.calculatedNetUnitPrice())
                    .append("|lim=").append(formatLimits(line.serverHardLimits()));
        }
        for (ValidatedOffer v : validatedOffers) {
            CatalogOffer o = v.offer();
            sb.append("|O=").append(o.offerId())
                    .append('@').append(o.offerVersion())
                    .append(':').append(o.productExternalId())
                    .append(':').append(o.canonicalUnitPrice());
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String formatLimits(HardLimits l) {
        if (l == null) {
            return "NONE";
        }
        return l.absoluteMarginMinPct() + "/" + l.absolutePriceFloor() + "/" + l.absolutePriceCeiling()
                + "/" + l.maxTotalDiscountPct() + "/" + l.maxDiscretionaryDiscountPct();
    }

    private static QuoteCommercialStateLookup auditBackedQuoteState(PricingAuditLogRepository repo) {
        if (repo == null) {
            return QuoteCommercialStateLookup.unrecorded();
        }
        return (quoteExternalId, customerExternalId) -> {
            List<PricingAuditLog> history = repo.findByQuoteExternalIdOrderByExecutedAtDesc(quoteExternalId);
            int revision = history == null || history.isEmpty() ? 1 : history.size();
            return new TrustedQuoteMetadata(revision, null);
        };
    }

    /** Offline deterministic fixture ranking provider (zero live network/model calls). */
    public static AdvisoryRankingProvider defaultDeterministicOfflineProvider() {
        return input -> {
            List<ProviderOfferRanking> ranked = input.eligibleOffers().stream()
                    .sorted(Comparator
                            .comparing(CatalogOffer::canonicalUnitPrice, Comparator.reverseOrder())
                            .thenComparing(CatalogOffer::offerId))
                    .map(offer -> new ProviderOfferRanking(
                            offer.offerId(),
                            offer.offerVersion(),
                            offer.canonicalUnitPrice(),
                            new BigDecimal("0.75")))
                    .toList();
            return new ProviderRankingOutput(
                    "offline-fixture-ranking-v1",
                    input.quoteRevision(),
                    input.commercialDigest(),
                    ranked);
        };
    }

    public enum AdvisoryStatus {
        RANKED,
        DISABLED_BY_POLICY,
        INSUFFICIENT_EVIDENCE,
        NO_ELIGIBLE_ALTERNATIVES,
        ADVISORY_TIMEOUT,
        ADVISORY_UNAVAILABLE,
        STALE_ADVISORY_REPLAY
    }

    /** Server-owned policy provider for hard limits — never caller-supplied, never invented defaults. */
    @FunctionalInterface
    public interface ComparisonPolicyProvider {
        Optional<HardLimits> resolve(
                String customerExternalId,
                CustomerSegment segment,
                String productExternalId,
                String currency,
                LocalDate asOfDate);

        static ComparisonPolicyProvider none() {
            return (cust, seg, sku, ccy, date) -> Optional.empty();
        }
    }

    /** Server-owned lookup for trusted quote revision and price guarantee (never caller-forged or +30d fabricated). */
    @FunctionalInterface
    public interface QuoteCommercialStateLookup {
        TrustedQuoteMetadata find(String quoteExternalId, String customerExternalId);

        static QuoteCommercialStateLookup unrecorded() {
            return (q, c) -> new TrustedQuoteMetadata(1, null);
        }
    }

    public record TrustedQuoteMetadata(int revisionNumber, Instant priceGuaranteeEndsAt) {
    }

    @FunctionalInterface
    public interface AdvisoryRankingProvider {
        ProviderRankingOutput rank(ProviderRankingInput input);
    }

    public static final class AdvisoryTimeoutException extends RuntimeException {
        public AdvisoryTimeoutException(String message) {
            super(message);
        }
    }

    public record ProviderRankingInput(
            String quoteExternalId,
            int quoteRevision,
            String commercialDigest,
            LocalDate pricingDate,
            String currency,
            List<CatalogOffer> eligibleOffers) {
        public ProviderRankingInput {
            eligibleOffers = eligibleOffers == null ? List.of() : List.copyOf(eligibleOffers);
        }
    }

    public record ProviderOfferRanking(
            String offerId,
            String offerVersion,
            BigDecimal providerReportedPrice,
            BigDecimal expectedWinRate) {
    }

    public record ProviderRankingOutput(
            String providerModelId,
            int snapshotQuoteRevision,
            String snapshotCommercialDigest,
            List<ProviderOfferRanking> rankings) {
        public ProviderRankingOutput {
            rankings = rankings == null ? List.of() : List.copyOf(rankings);
        }
    }

    public record ExcludedOffer(String offerId, String offerVersion, String reasonCode) {
    }

    public record RankedAlternative(
            int rank,
            int boundLineIndex,
            String offerId,
            String offerVersion,
            String productExternalId,
            String currency,
            BigDecimal canonicalUnitPrice,
            BigDecimal netDeltaFromCurrent,
            BigDecimal expectedWinRate,
            BigDecimal unitCost,
            BigDecimal floorPrice,
            BigDecimal marginFraction,
            BigDecimal marginImpact,
            List<String> requiredApprovalSignals,
            String riskLevel,
            boolean providerPriceMismatchCorrected,
            boolean draftOnly,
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
            boolean draftOnly,
            boolean authorizesQuotedPrice,
            boolean clearsApprovalRequirement,
            String approvalAuthorityOwner,
            BigDecimal preservedCalculatedNetUnitPrice,
            String preservedApprovalState,
            String preservedApprovalTier,
            List<String> preservedApprovalReasons,
            Instant preservedPriceGuaranteeEndsAt,
            ObserveOnlyMarginFact observeOnlyMarginFact,
            List<ObserveOnlyMarginFact> lineMarginFacts,
            List<RankedAlternative> rankedAlternatives,
            List<ExcludedOffer> excludedOffers,
            int tamperedProviderPricesIgnored,
            boolean canonicalValuesEnforced,
            boolean costRedacted) {
    }

    public record BaseRevisionSummary(
            String quoteExternalId,
            int quoteRevision,
            String commercialDigest,
            BigDecimal calculatedNetUnitPrice,
            String approvalState,
            String approvalTier,
            List<String> approvalReasons,
            Instant priceGuaranteeEndsAt) {
    }

    public record SeparateRevisionComparison(
            int baseRevisionNumber,
            int comparisonRevisionNumber,
            boolean mutatedBaseRevision,
            BaseRevisionSummary untouchedBaseSummary,
            AdvisoryComparisonResult comparisonRevisionResult) {
    }

    private record OfferKey(String offerId, String offerVersion) {
    }

    private record ValidatedOffer(CatalogOffer offer, LineCommercialState boundLine, List<String> bc04Signals) {
    }

    private record ValidationDecision(
            boolean eligible,
            boolean insufficientEvidence,
            String reasonCode,
            LineCommercialState boundLine,
            List<String> bc04Signals) {
        static ValidationDecision accepted(LineCommercialState boundLine, List<String> signals) {
            return new ValidationDecision(true, false, null, boundLine, signals);
        }

        static ValidationDecision excluded(String reasonCode, boolean insufficientEvidence) {
            return new ValidationDecision(false, insufficientEvidence, reasonCode, null, List.of());
        }
    }

    private record LineCommercialState(
            int lineIndex,
            String productExternalId,
            int quantity,
            BigDecimal listUnitPrice,
            BigDecimal eligibleBaseUnitPrice,
            BigDecimal calculatedNetUnitPrice,
            BigDecimal unitCost,
            BigDecimal rawMarginPct,
            BigDecimal costDerivedFloorPrice,
            GuidanceBandDto guidanceBandDto,
            Guidance guidance,
            HardLimits serverHardLimits,
            ObserveOnlyMarginFact observeOnlyMarginFact) {
    }

    private record TrustedPricingState(
            String quoteExternalId,
            int quoteRevision,
            Customer customer,
            List<LineCommercialState> lines,
            List<ObserveOnlyMarginFact> lineMarginFacts,
            String approvalState,
            String approvalTier,
            List<String> approvalReasons,
            Instant priceGuaranteeEndsAt) {
        BigDecimal primaryCalculatedNetUnitPrice() {
            return lines.isEmpty() ? null : lines.get(0).calculatedNetUnitPrice();
        }
    }
}
