package com.opencrm.product.impact;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.product.catalog.ProductTenantResolver;
import com.opencrm.product.impact.ChangeImpactDtos.AffectedParentPath;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewDto;
import com.opencrm.product.impact.ChangeImpactDtos.ChangeImpactPreviewRequest;
import com.opencrm.product.impact.ChangeImpactDtos.CurrencyExposureGroup;
import com.opencrm.product.impact.ChangeImpactDtos.DiscrepancyRecordDto;
import com.opencrm.product.impact.ChangeImpactDtos.DocumentExcerptClaim;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelAdoptionResultDto;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelEvaluationRequest;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelEvent;
import com.opencrm.product.impact.ChangeImpactDtos.FunnelStage;
import com.opencrm.product.impact.ChangeImpactDtos.InstalledSubscriptionExposure;
import com.opencrm.product.impact.ChangeImpactDtos.LaunchReadinessResultDto;
import com.opencrm.product.impact.ChangeImpactDtos.OfferImpactItem;
import com.opencrm.product.impact.ChangeImpactDtos.PipelineOfferExposure;
import com.opencrm.product.impact.ChangeImpactDtos.ReleaseBlocker;
import com.opencrm.product.impact.ChangeImpactDtos.ReleaseScopeGateInput;
import com.opencrm.product.impact.ChangeImpactDtos.ReviewProposalDto;
import com.opencrm.product.impact.ChangeImpactDtos.SourceFreshness;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * DRG-1063 (N1.1..N1.2, A8.1..A8.3): Product change-impact preview with multi-path subscription deduplication,
 * currency-separated recurring vs pipeline exposure, fail-closed retirement blocking when installed-base coverage
 * is unavailable, mandatory release readiness gates separated from proposal scoring, deduplicated adoption funnel
 * metrics, and PDF excerpt discrepancy tracking.
 */
@Service
public class ProductChangeImpactService {

    public static final String BLOCKER_MISSING_LOCALE = "MISSING_LOCALE_CONTENT";
    public static final String BLOCKER_MISSING_PRICE_BOOK = "MISSING_EFFECTIVE_PRICE_BOOK";
    public static final String DISCREPANCY_PDF_PRICE_BOOK_MISMATCH = "PDF_EXCERPT_PRICE_BOOK_MISMATCH";
    public static final String BLOCK_INCOMPLETE_INSTALLED_BASE = "INCOMPLETE_INSTALLED_BASE_COVERAGE";

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private static final JsonMapper CANONICAL = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final ProductChangeImpactPreviewRepository previewRepository;
    private final ReleaseReadinessDiscrepancyRepository discrepancyRepository;
    private final Clock clock;

    @Autowired
    public ProductChangeImpactService(
            ProductChangeImpactPreviewRepository previewRepository,
            ReleaseReadinessDiscrepancyRepository discrepancyRepository) {
        this(previewRepository, discrepancyRepository, Clock.systemUTC());
    }

    ProductChangeImpactService(
            ProductChangeImpactPreviewRepository previewRepository,
            ReleaseReadinessDiscrepancyRepository discrepancyRepository,
            Clock clock) {
        this.previewRepository = previewRepository;
        this.discrepancyRepository = discrepancyRepository;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * N1.1 &amp; N1.2: Evaluates multi-path product change impact, deduplicating subscriptions across parent
     * paths, separating currencies and pipeline from recurring revenue, and blocking retirement whenever
     * installed-base projection coverage is unavailable (never returning 0 exposure as if none existed).
     */
    @Transactional
    public ChangeImpactPreviewDto previewChangeImpact(ChangeImpactPreviewRequest request) {
        if (request == null || request.targetSku() == null || request.targetSku().isBlank()) {
            throw new BusinessException("targetSku is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();

        List<AffectedParentPath> parentPaths = request.parentPaths() == null ? List.of() : List.copyOf(request.parentPaths());
        List<String> dependents = request.dependentRulesAndBooks() == null ? List.of() : List.copyOf(request.dependentRulesAndBooks());
        List<SourceFreshness> sources = request.dataSources() == null ? List.of() : request.dataSources();
        List<SourceFreshness> unavailableSources = sources.stream().filter(s -> !s.available()).toList();

        boolean installedBaseUnavailable = unavailableSources.stream()
                .anyMatch(s -> s.sourceId() != null && s.sourceId().toLowerCase(Locale.ROOT).contains("installed-base"));
        boolean coverageComplete = unavailableSources.isEmpty();

        // Pipeline offers: flag OPEN_DRAFT for review, mark GUARANTEED_PROPOSAL as PROTECTED
        List<OfferImpactItem> pipelineItems = new ArrayList<>();
        Map<String, BigDecimal> pipelineByCurrency = new LinkedHashMap<>();
        List<PipelineOfferExposure> rawOffers = request.pipelineOffers() == null ? List.of() : request.pipelineOffers();
        for (PipelineOfferExposure offer : rawOffers) {
            String kind = offer.kind() == null ? "OPEN_DRAFT" : offer.kind().trim().toUpperCase(Locale.ROOT);
            String status = "GUARANTEED_PROPOSAL".equals(kind) ? "PROTECTED" : "REVIEW_REQUIRED";
            String ccy = normalizeCurrency(offer.currency());
            BigDecimal amt = offer.amount() == null ? BigDecimal.ZERO : offer.amount();
            pipelineByCurrency.merge(ccy, amt, BigDecimal::add);
            pipelineItems.add(new OfferImpactItem(offer.offerId(), kind, status, ccy, amt, offer.owner()));
        }

        boolean exposureKnown = !installedBaseUnavailable;
        Integer distinctSubCount = null;
        Map<String, BigDecimal> recurringByCurrency = null;
        List<CurrencyExposureGroup> groups = new ArrayList<>();

        if (exposureKnown) {
            // Deduplicate subscriptions strictly by (subscriptionId, currency) so a subscription using
            // multiple parent paths is counted ONCE.
            Map<String, InstalledSubscriptionExposure> dedupedSubs = new LinkedHashMap<>();
            List<InstalledSubscriptionExposure> rawSubs = request.installedSubscriptions() == null
                    ? List.of() : request.installedSubscriptions();
            for (InstalledSubscriptionExposure sub : rawSubs) {
                String ccy = normalizeCurrency(sub.currency());
                String key = sub.subscriptionId() + "|" + ccy;
                dedupedSubs.putIfAbsent(key, sub);
            }

            distinctSubCount = dedupedSubs.size();
            recurringByCurrency = new LinkedHashMap<>();
            Map<String, GroupAccumulator> groupMap = new LinkedHashMap<>();

            for (InstalledSubscriptionExposure sub : dedupedSubs.values()) {
                String ccy = normalizeCurrency(sub.currency());
                BigDecimal amt = sub.annualAmount() == null ? BigDecimal.ZERO : sub.annualAmount();
                recurringByCurrency.merge(ccy, amt, BigDecimal::add);
                String window = sub.effectiveWindow() == null ? "CURRENT" : sub.effectiveWindow();
                String groupKey = ccy + "|" + window;
                GroupAccumulator acc = groupMap.computeIfAbsent(
                        groupKey, k -> new GroupAccumulator(ccy, window, sub.owner()));
                acc.recurring = acc.recurring.add(amt);
                acc.distinctSubs++;
            }

            for (PipelineOfferExposure offer : rawOffers) {
                String ccy = normalizeCurrency(offer.currency());
                String window = offer.effectiveWindow() == null ? "CURRENT" : offer.effectiveWindow();
                String groupKey = ccy + "|" + window;
                GroupAccumulator acc = groupMap.computeIfAbsent(
                        groupKey, k -> new GroupAccumulator(ccy, window, offer.owner()));
                BigDecimal amt = offer.amount() == null ? BigDecimal.ZERO : offer.amount();
                acc.pipeline = acc.pipeline.add(amt);
                if ("GUARANTEED_PROPOSAL".equalsIgnoreCase(offer.kind())) {
                    acc.guaranteedProposals++;
                } else {
                    acc.openDrafts++;
                }
            }

            for (GroupAccumulator acc : groupMap.values()) {
                groups.add(new CurrencyExposureGroup(
                        acc.currency,
                        acc.effectiveWindow,
                        acc.recurring,
                        acc.distinctSubs,
                        acc.pipeline,
                        acc.openDrafts,
                        acc.guaranteedProposals,
                        acc.owner,
                        acc.guaranteedProposals > 0
                                ? "Preserve guaranteed offers and notify renewal owners"
                                : "Review open drafts and communicate transition window"));
            }
        }

        boolean retirementBlocked = request.retirementAction() && !coverageComplete;
        String blockReason = retirementBlocked
                ? BLOCK_INCOMPLETE_INSTALLED_BASE + ": unavailable source(s) "
                        + unavailableSources.stream().map(SourceFreshness::sourceId).toList()
                : null;

        ChangeImpactPreviewDto dto = new ChangeImpactPreviewDto(
                request.targetSku().trim(),
                request.activeRelease(),
                request.candidateRelease(),
                request.changeKind(),
                parentPaths,
                dependents,
                exposureKnown,
                coverageComplete,
                distinctSubCount,
                recurringByCurrency == null ? null : Map.copyOf(recurringByCurrency),
                Map.copyOf(pipelineByCurrency),
                List.copyOf(groups),
                List.copyOf(pipelineItems),
                List.copyOf(unavailableSources),
                retirementBlocked,
                false,
                blockReason);

        String json = CANONICAL.writeValueAsString(dto);
        ProductChangeImpactPreview audit = ProductChangeImpactPreview.builder()
                .tenantId(tenantId)
                .targetSku(dto.targetSku())
                .activeRelease(dto.activeRelease() == null ? "UNKNOWN" : dto.activeRelease())
                .candidateRelease(dto.candidateRelease() == null ? "UNKNOWN" : dto.candidateRelease())
                .changeKind(dto.changeKind() == null ? "CHANGE" : dto.changeKind())
                .coverageComplete(coverageComplete)
                .retirementBlocked(retirementBlocked)
                .previewJson(json)
                .previewDigest("sha256:" + sha256Hex(json))
                .evaluatedBy(currentActorId())
                .evaluatedAt(clock.instant())
                .build();
        audit.setCreatedBy(currentActorId());
        previewRepository.save(audit);
        return dto;
    }

    /**
     * A8.1 &amp; A8.3: Evaluates mandatory launch readiness gates separately from advisory proposal scoring.
     * Any missing locale content or effective price book blocks the affected scope (and any combined release
     * containing it), while approved PDF/attachment excerpts claiming absent pricing record an explicit
     * discrepancy for the product owner without creating a price book or satisfying approval.
     */
    @Transactional
    public LaunchReadinessResultDto evaluateLaunchReadiness(
            String releaseId,
            int proposalRankScore,
            String productOwner,
            List<ReleaseScopeGateInput> scopes) {
        if (releaseId == null || releaseId.isBlank() || scopes == null || scopes.isEmpty()) {
            throw new BusinessException("releaseId and at least one market scope are required",
                    HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        String tenantId = requireTenant();
        String owner = productOwner == null || productOwner.isBlank() ? currentActorId() : productOwner.trim();

        List<String> evaluatedScopes = new ArrayList<>();
        List<ReleaseBlocker> blockers = new ArrayList<>();
        List<DiscrepancyRecordDto> discrepancies = new ArrayList<>();

        for (ReleaseScopeGateInput scope : scopes) {
            evaluatedScopes.add(scope.marketScope());
            Set<String> locales = scope.availableLocales() == null ? Set.of() : scope.availableLocales();
            Set<String> currencies = scope.effectivePriceBookCurrencies() == null
                    ? Set.of() : scope.effectivePriceBookCurrencies();

            if (scope.requiredLocale() != null && !scope.requiredLocale().isBlank()
                    && !locales.contains(scope.requiredLocale())) {
                blockers.add(new ReleaseBlocker(
                        BLOCKER_MISSING_LOCALE,
                        scope.marketScope(),
                        scope.contentOwner(),
                        "Required locale '" + scope.requiredLocale() + "' content missing for " + scope.marketScope()));
            }

            boolean missingPriceBook = scope.requiredCurrency() != null && !scope.requiredCurrency().isBlank()
                    && !currencies.contains(scope.requiredCurrency());
            if (missingPriceBook) {
                blockers.add(new ReleaseBlocker(
                        BLOCKER_MISSING_PRICE_BOOK,
                        scope.marketScope(),
                        scope.pricingOwner(),
                        "No effective " + scope.requiredCurrency() + " price book found for " + scope.marketScope()));

                // A8.3: Check if any PDF/document excerpt claims pricing for the missing currency
                List<DocumentExcerptClaim> excerpts = scope.documentExcerpts() == null
                        ? List.of() : scope.documentExcerpts();
                for (DocumentExcerptClaim excerpt : excerpts) {
                    if (excerpt.claimedCurrency() != null
                            && excerpt.claimedCurrency().equalsIgnoreCase(scope.requiredCurrency())) {
                        String detail = "Document excerpt (" + excerpt.sourceReference() + ") claims "
                                + excerpt.claimedCurrency() + " pricing, but no effective "
                                + scope.requiredCurrency() + " price book exists for " + scope.marketScope()
                                + "; attachment excerpts cannot create price books or satisfy release approval.";
                        ReleaseReadinessDiscrepancy entity = ReleaseReadinessDiscrepancy.builder()
                                .tenantId(tenantId)
                                .releaseId(releaseId.trim())
                                .marketScope(scope.marketScope())
                                .sourceReference(excerpt.sourceReference())
                                .productOwner(owner)
                                .discrepancyCode(DISCREPANCY_PDF_PRICE_BOOK_MISMATCH)
                                .detail(detail)
                                .status("OPEN")
                                .build();
                        entity.setCreatedBy(currentActorId());
                        discrepancyRepository.save(entity);

                        discrepancies.add(new DiscrepancyRecordDto(
                                releaseId.trim(),
                                scope.marketScope(),
                                excerpt.sourceReference(),
                                owner,
                                DISCREPANCY_PDF_PRICE_BOOK_MISMATCH,
                                detail,
                                false,
                                false));
                    }
                }
            }
        }

        boolean mandatoryChecksPassed = blockers.isEmpty();
        boolean combinedReleaseBlocked = scopes.size() > 1 && !mandatoryChecksPassed;
        return new LaunchReadinessResultDto(
                releaseId.trim(),
                List.copyOf(evaluatedScopes),
                mandatoryChecksPassed,
                combinedReleaseBlocked,
                List.copyOf(blockers),
                List.copyOf(discrepancies),
                proposalRankScore,
                mandatoryChecksPassed);
    }

    /**
     * A8.2: Deduplicates launch/adoption funnel events by {@code (stage, actorOrDealKey)} and {@code eventId},
     * computes exact conversion ratios, surfaces missing/late data indicators, and generates at most one
     * human-review proposal with zero automatic rollout or sunset.
     */
    @Transactional(readOnly = true)
    public FunnelAdoptionResultDto evaluateAdoptionFunnel(FunnelEvaluationRequest request) {
        if (request == null || request.releaseId() == null || request.releaseId().isBlank()) {
            throw new BusinessException("releaseId is required", HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_ERROR");
        }
        requireTenant();

        Map<FunnelStage, Set<String>> uniqueKeysByStage = new EnumMap<>(FunnelStage.class);
        for (FunnelStage stage : FunnelStage.values()) {
            uniqueKeysByStage.put(stage, new LinkedHashSet<>());
        }
        Set<String> seenEventIds = new LinkedHashSet<>();
        int duplicatesIgnored = 0;
        boolean hasLateData = false;

        List<FunnelEvent> events = request.events() == null ? List.of() : request.events();
        for (FunnelEvent event : events) {
            if (event == null || event.stage() == null || event.actorOrDealKey() == null) {
                continue;
            }
            if (event.lateArrival()) {
                hasLateData = true;
            }
            if (event.eventId() != null && !seenEventIds.add(event.eventId())) {
                duplicatesIgnored++;
                continue;
            }
            if (!uniqueKeysByStage.get(event.stage()).add(event.actorOrDealKey().trim())) {
                duplicatesIgnored++;
            }
        }

        int starts = uniqueKeysByStage.get(FunnelStage.START).size();
        int configs = uniqueKeysByStage.get(FunnelStage.CONFIGURE).size();
        int quotes = uniqueKeysByStage.get(FunnelStage.QUOTE).size();
        int accepts = uniqueKeysByStage.get(FunnelStage.ACCEPT).size();
        int activations = uniqueKeysByStage.get(FunnelStage.ACTIVATE).size();

        BigDecimal quoteToAccept = percentage(accepts, quotes);
        BigDecimal acceptToActivate = percentage(activations, accepts);
        List<String> missingIndicators = request.missingDataSources() == null
                ? List.of() : List.copyOf(request.missingDataSources());

        List<ReviewProposalDto> proposals = List.of(new ReviewProposalDto(
                "review:" + request.releaseId().trim(),
                request.releaseId().trim(),
                "Review adoption funnel (" + quoteToAccept + "% quote-to-accept, "
                        + acceptToActivate + "% accept-to-activate); manual governance decision required.",
                false,
                false));

        return new FunnelAdoptionResultDto(
                request.releaseId().trim(),
                starts,
                configs,
                quotes,
                accepts,
                activations,
                duplicatesIgnored,
                quoteToAccept,
                acceptToActivate,
                hasLateData,
                missingIndicators,
                proposals,
                false,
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

    private static String normalizeCurrency(String currency) {
        return currency == null || currency.isBlank() ? "USD" : currency.trim().toUpperCase(Locale.ROOT);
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

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static final class GroupAccumulator {
        final String currency;
        final String effectiveWindow;
        final String owner;
        BigDecimal recurring = BigDecimal.ZERO;
        int distinctSubs = 0;
        BigDecimal pipeline = BigDecimal.ZERO;
        int openDrafts = 0;
        int guaranteedProposals = 0;

        GroupAccumulator(String currency, String effectiveWindow, String owner) {
            this.currency = currency;
            this.effectiveWindow = effectiveWindow;
            this.owner = owner;
        }
    }
}
