package com.opencrm.quote.quote;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.client.AssetReadClient;
import com.opencrm.quote.client.InstalledAssetView;
import com.opencrm.quote.client.RenewalPolicyClient;
import com.opencrm.quote.client.RenewalPolicyView;
import com.opencrm.quote.client.RenewalResolveClient;
import com.opencrm.quote.client.SubscriptionScheduleClient;
import com.opencrm.quote.client.SubscriptionScheduleView;
import com.opencrm.quote.lineitem.LineItemCreateRequest;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.lineitem.QuoteLineItemRepository;
import com.opencrm.quote.ramp.RampPriceBasis;
import com.opencrm.quote.ramp.RampScheduleAttacher;
import com.opencrm.quote.ramp.RampScheduleDto;
import com.opencrm.quote.ramp.RampStepDto;
import com.opencrm.security.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Renewal lines taken from the account's active assets as of the target subscription's term end.
 * Prices each line with {@link RenewalPolicyClient} rungs applied by {@link QuoteContinuationPolicy}.
 */
final class AssetRenewalDrafts {

    static final String SOURCE_MODE = "FROM_ACTIVE_ASSETS";
    static final String DECISION_KIND = "RENEWAL_FROM_ACTIVE_ASSETS";
    static final String START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE = "START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE";
    static final String CONTRACTED_NET_PIN = "CONTRACTED_NET_PIN";

    private final AssetReadClient assets;
    private final RenewalPolicyClient policies;
    private final SubscriptionScheduleClient schedules;
    private final QuoteRepository quotes;
    private final QuoteLineItemRepository lines;
    private final QuoteNumberGenerator numbers;
    private final QuoteMapper mapper;
    private final RampScheduleAttacher attacher;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final CurrentActor actor;
    private final RenewalResolveClient renewalResolve;

    AssetRenewalDrafts(AssetReadClient assets, RenewalPolicyClient policies, SubscriptionScheduleClient schedules,
                       QuoteRepository quotes, QuoteLineItemRepository lines, QuoteNumberGenerator numbers,
                       QuoteMapper mapper, RampScheduleAttacher attacher, ObjectMapper json, JdbcTemplate jdbc,
                       CurrentActor actor) {
        this(assets, policies, schedules, quotes, lines, numbers, mapper, attacher, json, jdbc, actor, null);
    }

    AssetRenewalDrafts(AssetReadClient assets, RenewalPolicyClient policies, SubscriptionScheduleClient schedules,
                       QuoteRepository quotes, QuoteLineItemRepository lines, QuoteNumberGenerator numbers,
                       QuoteMapper mapper, RampScheduleAttacher attacher, ObjectMapper json, JdbcTemplate jdbc,
                       CurrentActor actor, RenewalResolveClient renewalResolve) {
        this.assets = assets;
        this.policies = policies;
        this.schedules = schedules;
        this.quotes = quotes;
        this.lines = lines;
        this.numbers = numbers;
        this.mapper = mapper;
        this.attacher = attacher;
        this.json = json;
        this.jdbc = jdbc;
        this.actor = actor;
        this.renewalResolve = renewalResolve;
    }

    QuoteContinuationPolicy.Plan preview(QuoteContinuationRequest request) {
        return price(request, true).plan();
    }

    QuoteDto author(QuoteContinuationRequest request) {
        Priced priced = price(request, true);
        SubscriptionScheduleView schedule = priced.schedule();
        QuoteContinuationPolicy.Plan plan = priced.plan();
        QuoteContinuationRequest stored = storedRequest(request, schedule, priced);
        Quote quote = Quote.builder()
                .name(request.getName() == null || request.getName().isBlank()
                        ? "RENEWAL " + schedule.getSubscriptionNumber() : request.getName())
                .quoteNumber(numbers.generate())
                .customerExternalId(schedule.getCustomerId())
                .currency(schedule.getCurrencyCode())
                .status(QuoteStatus.DRAFT)
                .dealType(DealType.RENEWAL)
                .continuationOperation(QuoteContinuationRequest.Operation.RENEWAL)
                .targetSubscriptionNumber(schedule.getSubscriptionNumber())
                .tenantId(QuoteContinuationService.draftTenant(lines, schedule.getCustomerId(),
                        priced.lines().stream().map(pricedLine -> pricedLine.source()).toList()))
                .observedRevision(schedule.getCommercialRevision())
                .subscriptionEffectiveDate(plan.startDate())
                .durationInMonths(plan.termMonths())
                .startDate(plan.startDate())
                .endDate(plan.endDate())
                .continuationRequestJson(write(stored))
                .rampScheduleStale(true)
                .priceStale(true)
                .build();
        quote = quotes.save(quote);
        int sort = 0;
        for (PricedLine pricedLine : priced.lines()) {
            quote.getLineItems().add(saveLine(quote, pricedLine, sort));
            sort++;
        }
        QuoteDto draft = mapper.toDto(quote);
        if (draft.getId() == null) {
            throw new IllegalStateException("Renewal draft was not persisted");
        }
        recordDecision(draft, priced, stored);
        return draft;
    }

    QuoteContinuationPolicy.Plan validate(Quote quote, List<QuoteLineItem> items, QuoteContinuationRequest stored) {
        if (stored.getRenewalSourceMode() != QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS) {
            throw invalid("Continuation source mode has changed; author a fresh continuation");
        }
        Priced priced = price(stored, false);
        QuoteContinuationPolicy.Plan plan = priced.plan();
        if (!Objects.equals(quote.getTargetSubscriptionNumber(), priced.schedule().getSubscriptionNumber())
                || !Objects.equals(quote.getCustomerExternalId(), priced.schedule().getCustomerId())
                || !Objects.equals(quote.getCurrency(), priced.schedule().getCurrencyCode())
                || !Objects.equals(quote.getObservedRevision(), priced.schedule().getCommercialRevision())
                || quote.getDealType() != DealType.RENEWAL
                || (quote.getContinuationOperation() != null
                    && quote.getContinuationOperation() != QuoteContinuationRequest.Operation.RENEWAL)
                || !Objects.equals(quote.getSubscriptionEffectiveDate(), plan.startDate())
                || !Objects.equals(quote.getStartDate(), plan.startDate())
                || !Objects.equals(quote.getEndDate(), plan.endDate())
                || quote.getDurationInMonths() != plan.termMonths()) {
            throw invalid("Continuation commercial identities have changed; author a fresh continuation");
        }
        if (!priced.assetIds().equals(stored.getRenewalAssetIds())) {
            throw invalid("Active assets changed; author a fresh continuation");
        }
        List<QuoteLineItem> live = items == null ? List.of() : items.stream().filter(line -> !line.isDeleted()).toList();
        List<QuoteLineItem> recurring = live.stream().filter(AcceptedRampSnapshots::recurring).toList();
        if (recurring.size() != priced.lines().size() || live.size() != priced.lines().size()) {
            throw invalid("This continuation must retain the active-asset lines it was authored with");
        }
        for (int i = 0; i < recurring.size(); i++) {
            assertLine(recurring.get(i), priced.lines().get(i));
        }
        if (quote.getContinuationOperation() == null) {
            quote.setContinuationOperation(QuoteContinuationRequest.Operation.RENEWAL);
        }
        return plan;
    }

    /** {@code callerSupplied}: a person gave the subscription number on this call, so the tenant guard applies; a stored quote's was checked when it was authored. */
    private Priced price(QuoteContinuationRequest request, boolean callerSupplied) {
        if (request == null || request.getOperation() != QuoteContinuationRequest.Operation.RENEWAL
                || request.getRenewalSourceMode() != QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS) {
            throw invalid("From active assets is a renewal source mode");
        }
        if (request.getUpliftPercent() != null) {
            throw invalid("Renewal from active assets prices through the renewal policy");
        }
        if (request.getTargetSubscriptionNumber() == null || request.getTargetSubscriptionNumber().isBlank()) {
            throw invalid("A target subscription is required");
        }
        if (callerSupplied) schedules.requireVisibleToCaller(request.getTargetSubscriptionNumber());
        SubscriptionScheduleView schedule = schedules.byNumber(request.getTargetSubscriptionNumber());
        if (schedule == null || schedule.getEndDate() == null || schedule.getCustomerId() == null
                || schedule.getCustomerId().isBlank()) {
            throw invalid("Target subscription has no term end to read assets against");
        }
        if (!Objects.equals(request.getTargetSubscriptionNumber(), schedule.getSubscriptionNumber())
                || !Objects.equals(request.getCustomerExternalId(), schedule.getCustomerId())
                || !Objects.equals(request.getCurrency(), schedule.getCurrencyCode())
                || !Objects.equals(request.getObservedRevision(), schedule.getCommercialRevision())) {
            throw invalid("Target subscription customer, currency or observed revision has changed");
        }
        if (Boolean.FALSE.equals(schedule.getCanonicalLinkageVerified())) {
            throw invalid("Target subscription has an inconsistent canonical contract line");
        }
        LocalDate asOf = schedule.getEndDate();
        LocalDate renewalStart = request.getEffectiveDate() != null ? request.getEffectiveDate() : asOf.plusDays(1);
        UUID policyAccount = renewalPolicyAccount(request, schedule);
        UUID policyAgreement = request.getRenewalPolicyAgreementId();
        if (policyAccount == null && policyAgreement == null) {
            throw invalid("Renewal policy needs an account or agreement id");
        }
        // Select active assets as of term end, but fetch renewal policies as of renewal start (e.g. March 31 -> April 1).
        List<SelectedAsset> selected = select(assets.installedBase(schedule.getCustomerId(), asOf), schedule, request);
        RenewalResolveClient resolveClient = this.renewalResolve;
        Map<String, List<RenewalPolicyView>> rungsByLine = new HashMap<>();
        List<PricedLine> pricedLines = new ArrayList<>();
        List<QuoteContinuationPolicy.Period> periods = new ArrayList<>();
        BigDecimal tcv = BigDecimal.ZERO;
        for (SelectedAsset selection : selected) {
            InstalledAssetView asset = selection.asset();
            SubscriptionScheduleView.Line source = selection.source();
            UUID canonicalLineId = Boolean.TRUE.equals(schedule.getCanonicalLinkageVerified())
                    ? source.getCanonicalContractLineId() : null;
            UUID lineKey = canonicalLineId == null ? uuidOrNull(asset.contractLineId()) : canonicalLineId;
            String cacheKey = String.valueOf(policyAccount) + "|" + policyAgreement + "|" + lineKey + "|" + renewalStart;
            List<RenewalPolicyView> rungs = rungsByLine.computeIfAbsent(cacheKey,
                    _ -> policies.fetchRungs(policyAccount, policyAgreement, lineKey, renewalStart));
            int quantity = wholeQuantity(asset);
            QuoteContinuationPolicy.Plan linePlan;
            RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolvedPolicy;
            RenewalResolveClient.ResolutionDto pricingResolution = null;
            if (resolveClient != null) {
                QuoteContinuationRequest baseLineRequest = QuoteContinuationRequest.builder()
                        .operation(QuoteContinuationRequest.Operation.RENEWAL)
                        .targetSubscriptionNumber(schedule.getSubscriptionNumber())
                        .sourceSubscriptionLineUuid(source.getAcceptedLineUuid())
                        .observedRevision(schedule.getCommercialRevision())
                        .customerExternalId(schedule.getCustomerId())
                        .currency(schedule.getCurrencyCode())
                        .quantity(quantity)
                        .termMonths(request.getTermMonths())
                        .effectiveDate(request.getEffectiveDate())
                        .upliftPercent(BigDecimal.ZERO)
                        .build();
                QuoteContinuationPolicy.Plan basePlan = QuoteContinuationPolicy.plan(baseLineRequest, schedule);
                BigDecimal exitNet = exitNetOf(source);
                LocalDate planStartDate = basePlan.startDate();
                RenewalResolveClient.RenewalPriceAsOfPinsDto pins = new RenewalResolveClient.RenewalPriceAsOfPinsDto(
                        asOf,
                        CONTRACTED_NET_PIN,
                        null,
                        planStartDate,
                        CONTRACTED_NET_PIN,
                        null,
                        planStartDate,
                        CONTRACTED_NET_PIN,
                        null);
                List<RenewalResolveClient.RenewalResolveRungDto> wireRungs =
                        RenewalPolicyFiveRungResolver.toPricingResolveRungs(rungs);
                boolean upliftAlreadyApplied = exitPeriodUpliftAlreadyApplied(source);
                BigDecimal priorListUnit = priorListUnitOf(source, exitNet);
                RenewalResolveClient.RenewalResolveRequestDto resolveRequest =
                        new RenewalResolveClient.RenewalResolveRequestDto(
                                schedule.getCurrencyCode(),
                                exitNet,
                                BigDecimal.valueOf(quantity),
                                basePlan.termMonths(),
                                pins,
                                wireRungs,
                                source.getProductExternalId(),
                                planStartDate,
                                upliftAlreadyApplied,
                                priorListUnit);
                RenewalResolveClient.RenewalResolveResponseDto resolvedResponse = resolveClient.resolve(resolveRequest);
                pricingResolution = resolvedResponse.resolution();
                if ("START_FROM_SCRATCH".equals(pricingResolution.resolution())
                        || Boolean.TRUE.equals(pricingResolution.startFromScratch())) {
                    throw new BusinessException(
                            "Renewal policy resolved to START_FROM_SCRATCH; use START_FROM_SCRATCH renewal creation mode",
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            START_FROM_SCRATCH_REQUIRES_SCRATCH_MODE);
                }
                if (pricingResolution.unitPrice() == null || pricingResolution.unitPrice().signum() < 0) {
                    throw unresolvedBasis("Pricing resolver returned no unit price");
                }
                BigDecimal unitPrice = pricingResolution.unitPrice().setScale(4, RoundingMode.HALF_UP);
                BigDecimal lineTcv = pricingResolution.extendedAmount() != null
                        ? pricingResolution.extendedAmount().setScale(2, RoundingMode.HALF_UP)
                        : unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP)
                                .multiply(BigDecimal.valueOf(basePlan.termMonths())).setScale(2, RoundingMode.HALF_UP);
                QuoteContinuationPolicy.Period renewalPeriod = new QuoteContinuationPolicy.Period(
                        1, 1, basePlan.termMonths(), quantity, unitPrice);
                linePlan = new QuoteContinuationPolicy.Plan(
                        basePlan.startDate(), basePlan.endDate(), basePlan.termMonths(),
                        List.of(renewalPeriod), null, lineTcv);
                resolvedPolicy = resolvedPolicyForAudit(rungs, pricingResolution);
            } else {
                resolvedPolicy = RenewalPolicyFiveRungResolver.resolve(rungs);
                BigDecimal uplift = RenewalPolicyFiveRungResolver.upliftFor(resolvedPolicy);
                requireLocalPolicySupport(resolvedPolicy);
                QuoteContinuationRequest lineRequest = QuoteContinuationRequest.builder()
                        .operation(QuoteContinuationRequest.Operation.RENEWAL)
                        .targetSubscriptionNumber(schedule.getSubscriptionNumber())
                        .sourceSubscriptionLineUuid(source.getAcceptedLineUuid())
                        .observedRevision(schedule.getCommercialRevision())
                        .customerExternalId(schedule.getCustomerId())
                        .currency(schedule.getCurrencyCode())
                        .quantity(quantity)
                        .termMonths(request.getTermMonths())
                        .effectiveDate(request.getEffectiveDate())
                        .upliftPercent(uplift)
                        .build();
                linePlan = QuoteContinuationPolicy.plan(lineRequest, schedule);
            }
            pricedLines.add(new PricedLine(asset, source, quantity, linePlan, resolvedPolicy, pricingResolution));
            periods.add(linePlan.periods().getFirst());
            tcv = tcv.add(linePlan.tcv());
        }
        QuoteContinuationPolicy.Plan first = pricedLines.getFirst().plan();
        QuoteContinuationPolicy.Plan plan = new QuoteContinuationPolicy.Plan(
                first.startDate(), first.endDate(), first.termMonths(), List.copyOf(periods), null, tcv);
        return new Priced(schedule, asOf, policyAccount, List.copyOf(pricedLines), plan);
    }

    private static UUID renewalPolicyAccount(QuoteContinuationRequest request, SubscriptionScheduleView schedule) {
        UUID requestedAccount = request.getRenewalPolicyAccountId();
        if (!Boolean.TRUE.equals(schedule.getCanonicalLinkageVerified())) {
            return requestedAccount == null ? uuidOrNull(schedule.getCustomerId()) : requestedAccount;
        }
        UUID canonicalAccount = schedule.getCanonicalCustomerAccountId();
        if (canonicalAccount == null) {
            throw invalid("Target subscription has no verified customer account");
        }
        if (requestedAccount != null && !requestedAccount.equals(canonicalAccount)) {
            throw invalid("Renewal policy scope does not match the verified customer account");
        }
        if (request.getRenewalPolicyAgreementId() != null) {
            throw invalid("Target subscription has no verified renewal-policy agreement");
        }
        return canonicalAccount;
    }

    private List<SelectedAsset> select(List<InstalledAssetView> installed, SubscriptionScheduleView schedule,
                                            QuoteContinuationRequest request) {
        Map<String, SubscriptionScheduleView.Line> sources = new HashMap<>();
        boolean verified = Boolean.TRUE.equals(schedule.getCanonicalLinkageVerified());
        boolean hasCanonicalSource = false;
        if (schedule.getLines() != null) {
            for (SubscriptionScheduleView.Line line : schedule.getLines()) {
                if (line != null && line.getAcceptedLineUuid() != null && !line.getAcceptedLineUuid().isBlank()) {
                    registerSource(sources, line.getAcceptedLineUuid(), line);
                    if (verified && line.getCanonicalContractLineId() != null) {
                        registerSource(sources, line.getCanonicalContractLineId().toString(), line);
                        hasCanonicalSource = true;
                    }
                }
            }
        }
        if (verified && (!hasCanonicalSource || schedule.getSubscriptionId() == null)) {
            throw invalid("Target subscription has incomplete canonical contract line evidence");
        }
        String onlyLine = request.getContractLineId() == null || request.getContractLineId().isBlank()
                ? null : request.getContractLineId();
        List<SelectedAsset> selected = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> seenAcceptedLines = new HashSet<>();
        for (InstalledAssetView asset : installed == null ? List.<InstalledAssetView>of() : installed) {
            if (asset == null || !installedNow(asset.status())) {
                continue;
            }
            if (!Objects.equals(asset.accountId(), schedule.getCustomerId())
                    || (schedule.getSubscriptionId() != null && !schedule.getSubscriptionId().equals(asset.subscriptionId()))) {
                continue;
            }
            SubscriptionScheduleView.Line source = sources.get(asset.contractLineId());
            if (source == null) {
                continue;
            }
            if (onlyLine != null && !onlyLine.equals(asset.contractLineId())) {
                continue;
            }
            if (asset.assetId() == null || asset.assetId().isBlank() || !seen.add(asset.assetId())) {
                throw invalid("Active asset is missing a unique id");
            }
            if (verified && source.getCanonicalContractLineId() != null
                    && !Objects.equals(source.getProductExternalId(), asset.productRef())) {
                throw invalid("Active asset product does not match the canonical contract line");
            }
            if (!seenAcceptedLines.add(source.getAcceptedLineUuid())) {
                throw invalid("Multiple active assets claim the same accepted source line");
            }
            selected.add(new SelectedAsset(asset, source));
        }
        if (selected.isEmpty()) {
            throw invalid("No active assets to renew as of the term end");
        }
        selected.sort(Comparator.comparing(selection -> selection.asset().assetId()));
        return selected;
    }

    private static void registerSource(Map<String, SubscriptionScheduleView.Line> sources, String key,
                                       SubscriptionScheduleView.Line line) {
        SubscriptionScheduleView.Line existing = sources.putIfAbsent(key, line);
        if (existing != null && existing != line) {
            throw invalid("Target subscription has ambiguous canonical contract line evidence");
        }
    }

    private record SelectedAsset(InstalledAssetView asset, SubscriptionScheduleView.Line source) {}

    private static boolean installedNow(String status) {
        return "ACTIVE".equals(status) || "AMENDED".equals(status);
    }

    // DRG-1033 (A2): 5-rung per-field precedence is resolved by RenewalPolicyFiveRungResolver
    // (CLAUSE > LINE > AGREEMENT > ACCOUNT > RULES). Monetary caps/floors and non-exit bases
    // resolved from any rung still require the pricing resolver with a trusted as-of price-book version.
    private static void requireLocalPolicySupport(RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolved) {
        boolean upliftUsesBasis = "UPLIFT_PCT".equals(resolved.mode());
        if (resolved.maxDecreasePct() != null) {
            throw unresolvedBasis("Maximum decrease has no accepted renewal pricing contract");
        }
        if (Boolean.TRUE.equals(resolved.notAboveList())
                || (upliftUsesBasis && resolved.basis() != null && !"CONTRACTED_NET".equals(resolved.basis()))) {
            throw unresolvedBasis("Renewal policy requires a validated basis, list unit and as-of price-book version");
        }
        if (resolved.maxIncreasePct() != null || resolved.minIncreasePct() != null || resolved.minUnitAmount() != null
                || (resolved.priceAsOf() != null && !"EFFECTIVE_DATE".equals(resolved.priceAsOf()))) {
            throw unresolvedBasis("Renewal price controls require the pricing resolver and a trusted as-of price-book version");
        }
    }

    private static BusinessException unresolvedBasis(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "UNRESOLVED_BASIS");
    }

    private static int wholeQuantity(InstalledAssetView asset) {
        BigDecimal quantity = asset.quantity();
        if (quantity == null || quantity.signum() <= 0) {
            throw invalid("Asset " + asset.assetId() + " has no positive quantity");
        }
        try {
            return quantity.intValueExact();
        } catch (ArithmeticException ex) {
            throw invalid("Asset " + asset.assetId() + " quantity is not a whole number");
        }
    }

    private QuoteLineItem saveLine(Quote quote, PricedLine pricedLine, int sort) {
        QuoteContinuationPolicy.Period period = pricedLine.plan().periods().getFirst();
        BigDecimal unit = period.unitPrice();
        SubscriptionScheduleView.Line source = pricedLine.source();
        QuoteLineItem line = QuoteLineItem.builder()
                .quote(quote)
                .sourceSubscriptionLineUuid(source.getAcceptedLineUuid())
                .productExternalId(source.getProductExternalId())
                .productName(source.getProductName())
                .lineItemType(source.getLineItemType())
                .productType(source.getProductType())
                .billingFrequency(source.getBillingFrequency())
                .quantity(pricedLine.quantity())
                .listPrice(unit)
                .unitPrice(unit)
                .netPrice(unit)
                .extendedAmount(unit.multiply(BigDecimal.valueOf(pricedLine.quantity())))
                .sortOrder(sort)
                // DRG-448: a new renewal draft numbers its lines 1..n in their displayed order.
                .lineNumber(sort + 1)
                .metadata(write(Map.of("assetId", pricedLine.asset().assetId(), "renewalSourceMode", SOURCE_MODE)))
                .build();
        var prepared = attacher.prepare(quote, LineItemCreateRequest.builder()
                .productExternalId(source.getProductExternalId())
                .lineItemType(line.getLineItemType())
                .billingFrequency(source.getBillingFrequency())
                .quantity(pricedLine.quantity())
                .listPrice(unit)
                .schedule(RampScheduleDto.builder().steps(List.of(RampStepDto.builder()
                        .sequence(period.sequence())
                        .startMonth(period.startMonth())
                        .months(period.months())
                        .quantity(period.quantity())
                        .priceBasis(RampPriceBasis.ABSOLUTE)
                        .unitPrice(unit)
                        .build())).build())
                .build());
        attacher.attach(line, prepared);
        return lines.save(line);
    }

    private QuoteContinuationRequest storedRequest(QuoteContinuationRequest request, SubscriptionScheduleView schedule,
                                                   Priced priced) {
        return QuoteContinuationRequest.builder()
                .operation(QuoteContinuationRequest.Operation.RENEWAL)
                .renewalSourceMode(QuoteContinuationRequest.RenewalSourceMode.FROM_ACTIVE_ASSETS)
                .targetSubscriptionNumber(schedule.getSubscriptionNumber())
                .observedRevision(schedule.getCommercialRevision())
                .customerExternalId(schedule.getCustomerId())
                .currency(schedule.getCurrencyCode())
                .effectiveDate(request.getEffectiveDate())
                .termMonths(request.getTermMonths())
                .name(request.getName())
                .contractLineId(request.getContractLineId())
                .renewalPolicyAccountId(priced.policyAccountId())
                .renewalPolicyAgreementId(request.getRenewalPolicyAgreementId())
                .renewalAssetIds(priced.assetIds())
                .build();
    }

    private void assertLine(QuoteLineItem line, PricedLine expected) {
        QuoteContinuationPolicy.Period period = expected.plan().periods().getFirst();
        SubscriptionScheduleView.Line source = expected.source();
        if (!Objects.equals(line.getSourceSubscriptionLineUuid(), source.getAcceptedLineUuid())
                || !Objects.equals(line.getProductExternalId(), source.getProductExternalId())
                || line.getQuantity() != expected.quantity()
                || !Objects.equals(source.getBillingFrequency(), line.getBillingFrequency())
                || !Objects.equals(source.getLineItemType(), line.getLineItemType())
                || !Objects.equals(source.getProductType(), line.getProductType())
                || line.getUnitPrice() == null
                || line.getUnitPrice().compareTo(period.unitPrice()) != 0
                || !expected.asset().assetId().equals(assetIdOf(line))) {
            throw invalid("Continuation source, quantity or product has changed; author a fresh continuation");
        }
        var authored = com.opencrm.quote.ramp.RampScheduleViews.activeSteps(line);
        if (authored.size() != 1) {
            throw invalid("Continuation schedule has changed; author a fresh continuation");
        }
        var actual = authored.getFirst();
        if (actual.getSequence() != period.sequence() || actual.getStartMonth() != period.startMonth()
                || actual.getMonths() != period.months() || actual.getQuantity() != period.quantity()
                || !"ABSOLUTE".equals(actual.getPriceBasis()) || actual.getUnitPrice() == null
                || actual.getUnitPrice().compareTo(period.unitPrice()) != 0) {
            throw invalid("Continuation rates must match the renewal policy");
        }
    }

    private String assetIdOf(QuoteLineItem line) {
        if (line.getMetadata() == null) {
            return null;
        }
        try {
            JsonNode node = json.readTree(line.getMetadata());
            return node.path("assetId").asText(null);
        } catch (Exception ex) {
            return null;
        }
    }

    private void recordDecision(QuoteDto draft, Priced priced, QuoteContinuationRequest stored) {
        List<Map<String, Object>> lineFacts = new ArrayList<>();
        List<String> policyIds = new ArrayList<>();
        for (PricedLine line : priced.lines()) {
            RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolved = line.policy();
            UUID primaryPolicyId = resolved.primaryPolicyId();
            String policyId = primaryPolicyId == null ? null : primaryPolicyId.toString();
            for (UUID contributingId : resolved.contributingPolicyIds()) {
                String idStr = contributingId.toString();
                if (!policyIds.contains(idStr)) {
                    policyIds.add(idStr);
                }
            }
            Map<String, Object> fieldSourcesAudit = new LinkedHashMap<>();
            for (Map.Entry<String, RenewalPolicyFiveRungResolver.FieldSource> entry : resolved.fieldSources().entrySet()) {
                Map<String, Object> sourceMap = new LinkedHashMap<>();
                sourceMap.put("scopeKind", entry.getValue().scopeKind());
                sourceMap.put("policyId", entry.getValue().policyId() == null ? null : entry.getValue().policyId().toString());
                sourceMap.put("policyVersion", entry.getValue().policyVersion());
                fieldSourcesAudit.put(entry.getKey(), sourceMap);
            }
            Map<String, Object> fact = new LinkedHashMap<>();
            fact.put("assetId", line.asset().assetId());
            fact.put("contractLineId", line.asset().contractLineId());
            fact.put("quantity", line.quantity());
            fact.put("policyId", policyId);
            fact.put("mode", resolved.mode());
            fact.put("fieldSources", fieldSourcesAudit);
            fact.put("unitPrice", line.plan().periods().getFirst().unitPrice().toPlainString());
            if (line.pricingResolution() != null) {
                RenewalResolveClient.ResolutionDto res = line.pricingResolution();
                if (res.appliedRuleOrPolicyId() != null) {
                    fact.put("appliedRuleOrPolicyId", res.appliedRuleOrPolicyId());
                }
                if (res.clauseId() != null) {
                    fact.put("clauseId", res.clauseId());
                }
                if (res.explanationCode() != null) {
                    fact.put("explanationCode", res.explanationCode());
                }
                if (res.priceLocked() != null) {
                    fact.put("priceLocked", res.priceLocked());
                }
                if (res.upliftAlreadyApplied() != null) {
                    fact.put("upliftAlreadyApplied", res.upliftAlreadyApplied());
                }
                if (res.capApplied() != null && res.capApplied().normalized() != null) {
                    fact.put("capApplied", res.capApplied().normalized().toPlainString());
                }
                if (res.floorApplied() != null && res.floorApplied().normalized() != null) {
                    fact.put("floorApplied", res.floorApplied().normalized().toPlainString());
                }
            }
            lineFacts.add(fact);
        }
        Map<String, Object> inputs = new LinkedHashMap<>();
        inputs.put("sourceMode", SOURCE_MODE);
        inputs.put("assetIds", priced.assetIds());
        inputs.put("asOf", priced.asOf().toString());
        inputs.put("accountId", priced.schedule().getCustomerId());
        inputs.put("subscriptionNumber", priced.schedule().getSubscriptionNumber());
        inputs.put("policyAccountId", priced.policyAccountId() == null ? null : priced.policyAccountId().toString());
        inputs.put("lines", lineFacts);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("quoteId", draft.getId());
        outputs.put("quoteNumber", draft.getQuoteNumber());
        outputs.put("sourceMode", SOURCE_MODE);
        outputs.put("assetIds", priced.assetIds());
        outputs.put("dealType", DealType.RENEWAL.name());
        outputs.put("status", QuoteStatus.DRAFT.name());
        outputs.put("startDate", priced.plan().startDate().toString());
        outputs.put("endDate", priced.plan().endDate().toString());
        String policyId = policyIds.size() == 1 ? policyIds.getFirst() : "MULTIPLE";
        int inserted = jdbc.update(QuoteContinuationService.AUDIT_INSERT, draft.getId(), draft.getQuoteNumber(),
                DECISION_KIND, actor.self(), policyId, QuoteContinuationRequest.Operation.RENEWAL.name(), SOURCE_MODE,
                priced.schedule().getSubscriptionNumber(), null, write(inputs), write(outputs));
        if (inserted != 1) {
            throw new IllegalStateException("Renewal commercial decision was not recorded");
        }
        if (stored.getRenewalAssetIds() == null) {
            throw new IllegalStateException("Renewal asset ids were not recorded");
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception ex) {
            throw invalid("Cannot persist continuation context");
        }
    }

    private static UUID uuidOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(message, HttpStatus.CONFLICT, "SUBSCRIPTION_CONTINUATION_INVALID");
    }

    private static SubscriptionScheduleView.Period exitPeriodOf(SubscriptionScheduleView.Line source) {
        List<SubscriptionScheduleView.Period> active = source.getPeriods().stream()
                .filter(period -> period != null && !period.isRetired())
                .sorted(Comparator.comparing(
                        (SubscriptionScheduleView.Period period) -> period.getStartDate(),
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        if (active.isEmpty() || active.getLast().getNetUnitPrice() == null) {
            throw invalid("The selected source has no trusted co-termed exit unit rate");
        }
        return active.getLast();
    }

    private static BigDecimal exitNetOf(SubscriptionScheduleView.Line source) {
        return exitPeriodOf(source).getNetUnitPrice();
    }

    /**
     * Derives {@code priorListUnit} strictly from real exit-period evidence (explicit {@code priorListUnit},
     * {@code discountRate} in {@code [0, 1)}, or {@code grossPeriodAmount / periodAmount} ratio). Returns
     * {@code null} when no real list/discount evidence is present so {@code pricing-service} fails closed
     * instead of fabricating a list unit.
     */
    private static BigDecimal priorListUnitOf(SubscriptionScheduleView.Line source, BigDecimal exitNet) {
        SubscriptionScheduleView.Period exit = exitPeriodOf(source);
        if (exit.getPriorListUnit() != null && exit.getPriorListUnit().signum() > 0) {
            return exit.getPriorListUnit().setScale(4, RoundingMode.HALF_UP);
        }
        if (exitNet != null && exitNet.signum() > 0) {
            BigDecimal discountRate = exit.getDiscountRate();
            if (discountRate != null && discountRate.signum() >= 0 && discountRate.compareTo(BigDecimal.ONE) < 0) {
                BigDecimal netFactor = BigDecimal.ONE.subtract(discountRate);
                if (netFactor.signum() > 0) {
                    return exitNet.divide(netFactor, 4, RoundingMode.HALF_UP);
                }
            }
            BigDecimal gross = exit.getGrossPeriodAmount();
            BigDecimal netPeriod = exit.getPeriodAmount();
            if (gross != null && gross.signum() > 0 && netPeriod != null && netPeriod.signum() > 0) {
                return exitNet.multiply(gross).divide(netPeriod, 4, RoundingMode.HALF_UP);
            }
        }
        return null;
    }

    private static final Set<String> UPLIFT_APPLIED_EXPLANATION_CODES = Set.of(
            "RENEWAL_UPLIFT_APPLIED",
            "RENEWAL_UPLIFT_POLICY");

    private static boolean exitPeriodUpliftAlreadyApplied(SubscriptionScheduleView.Line source) {
        SubscriptionScheduleView.Period exit = exitPeriodOf(source);
        if (Boolean.TRUE.equals(exit.getUpliftAlreadyApplied())) {
            return true;
        }
        if (exit.getExplanationCodes() != null && exit.getExplanationCodes().stream()
                .filter(Objects::nonNull)
                .map(code -> code.trim().toUpperCase(java.util.Locale.ROOT))
                .anyMatch(UPLIFT_APPLIED_EXPLANATION_CODES::contains)) {
            return true;
        }
        return exit.isApplied() && "RENEWAL_UPLIFT_APPLIED".equalsIgnoreCase(source.getProvenance());
    }

    /**
     * Preserves the authoritative field sources returned by {@code pricing-service} in the audit record
     * (never discarding server-returned winners in favor of a pre-call local merge).
     */
    private static RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy resolvedPolicyForAudit(
            List<RenewalPolicyView> rungs,
            RenewalResolveClient.ResolutionDto resolution) {
        Map<UUID, Integer> versionById = new HashMap<>();
        if (rungs != null) {
            for (RenewalPolicyView rung : rungs) {
                if (rung != null && rung.id() != null) {
                    versionById.put(rung.id(), rung.policyVersion());
                }
            }
        }
        Map<String, RenewalPolicyFiveRungResolver.FieldSource> sources = new LinkedHashMap<>();
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_MODE, resolution.mode(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_BASIS, resolution.basis(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_UPLIFT_PERCENT_POINTS, resolution.percentPoints(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_MAX_INCREASE_PCT, resolution.maxIncreasePct(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_MIN_INCREASE_PCT, resolution.minIncreasePct(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_MIN_UNIT_AMOUNT, resolution.minUnitAmount(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_NOT_ABOVE_LIST, resolution.notAboveList(), versionById);
        addFieldSource(sources, "notBelowExitNet", resolution.notBelowExitNet(), versionById);
        addFieldSource(sources, RenewalPolicyFiveRungResolver.FIELD_PRICE_AS_OF, resolution.priceAsOf(), versionById);
        addFieldSource(sources, "overrideUnitAmount", resolution.overrideUnitAmount(), versionById);
        addFieldSource(sources, "priceLockUntil", resolution.priceLockUntil(), versionById);
        return new RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy(
                resolution.mode() == null ? null : resolution.mode().value(),
                resolution.basis() == null ? null : resolution.basis().value(),
                resolution.percentPoints() == null ? null : resolution.percentPoints().value(),
                resolution.maxIncreasePct() == null ? null : resolution.maxIncreasePct().value(),
                null,
                resolution.minIncreasePct() == null ? null : resolution.minIncreasePct().value(),
                resolution.minUnitAmount() == null ? null : resolution.minUnitAmount().value(),
                resolution.notAboveList() == null ? null : resolution.notAboveList().value(),
                resolution.priceAsOf() == null ? null : resolution.priceAsOf().value(),
                sources);
    }

    private static void addFieldSource(
            Map<String, RenewalPolicyFiveRungResolver.FieldSource> sources,
            String fieldName,
            RenewalResolveClient.FieldSourceDto<?> source,
            Map<UUID, Integer> versionById) {
        if (source == null || source.rung() == null || source.rung().isBlank()) {
            return;
        }
        UUID id = uuidOrNull(source.sourceId());
        int version = id == null ? 0 : versionById.getOrDefault(id, 0);
        sources.put(fieldName, new RenewalPolicyFiveRungResolver.FieldSource(source.rung(), id, version));
    }

    private record PricedLine(InstalledAssetView asset, SubscriptionScheduleView.Line source, int quantity,
                              QuoteContinuationPolicy.Plan plan,
                              RenewalPolicyFiveRungResolver.ResolvedRenewalPolicy policy,
                              RenewalResolveClient.ResolutionDto pricingResolution) {
    }

    private record Priced(SubscriptionScheduleView schedule, LocalDate asOf, UUID policyAccountId,
                          List<PricedLine> lines, QuoteContinuationPolicy.Plan plan) {
        List<String> assetIds() {
            return lines.stream().map(line -> line.asset().assetId()).toList();
        }
    }
}
