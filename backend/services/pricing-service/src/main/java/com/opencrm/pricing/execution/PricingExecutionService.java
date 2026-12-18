package com.opencrm.pricing.execution;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.pricing.pooling.PoolPlan;
import com.opencrm.pricing.pooling.PoolSchedule;
import com.opencrm.pricing.pooling.QuantityPooling;
import com.opencrm.pricing.execution.margin.CostBasisMarginEvaluator;
import com.opencrm.pricing.execution.margin.MarginAssessment;
import com.opencrm.pricing.execution.margin.MarginProperties;
import com.opencrm.pricing.execution.margin.MarginSource;
import com.opencrm.pricing.execution.margin.MarginStage;
import com.opencrm.pricing.execution.trace.CalculationTrace;
import com.opencrm.pricing.execution.trace.CalculationTraceCodec;
import com.opencrm.pricing.execution.trace.EncodedTrace;
import com.opencrm.pricing.execution.trace.TraceVersions;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.rules.engine.RuleDefinition;
import com.opencrm.rules.engine.RuleExecutionContext;
import com.opencrm.rules.engine.RuleExecutionResult;
import com.opencrm.rules.engine.RulesEngineType;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.customer.Customer;
import com.opencrm.pricing.customer.CustomerRepository;
import com.opencrm.pricing.integration.pricebook.PriceBookResolutionClient;
import com.opencrm.pricing.integration.pricebook.ProductEntryResolveDto;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.lines.LineWaterfall;
import com.opencrm.pricing.managed.PolicyCompiler;
import com.opencrm.pricing.managed.PolicyRegistry;
import com.opencrm.pricing.managed.PolicyRevision;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.product.PricingProductRepository;
import com.opencrm.pricing.rule.Rule;
import com.opencrm.pricing.rule.RuleRepository;
import com.opencrm.pricing.rule.RuleStatus;
import com.opencrm.pricing.ruleset.RuleSet;
import com.opencrm.pricing.ruleset.RuleSetRepository;
import com.opencrm.pricing.ramp.PricedPeriod;
import com.opencrm.pricing.ramp.RampPeriodPricer;
import com.opencrm.pricing.ramp.RampPricingProperties;
import com.opencrm.pricing.ramp.migration.HybridMigrationPolicy;
import com.opencrm.pricing.ramp.migration.MigrationCreditConsumptionLedger;
import com.opencrm.pricing.ramp.migration.MigrationWindowProperties;
import com.opencrm.pricing.ruleset.RuleSetStatus;
import com.opencrm.pricing.waterfall.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;

/**
 * Main orchestrator for pricing execution.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class PricingExecutionService {

    private final CustomerRepository customerRepository;
    private final PricingProductRepository pricingProductRepository;
    private final RuleSetRepository ruleSetRepository;
    private final RuleRepository ruleRepository;
    private final PriceBookResolutionClient priceBookResolutionClient;
    private final PricingAuditLogRepository auditLogRepository;
    private final PricingContextValidator contextValidator;
    private final MetricsCalculator metricsCalculator;
    private final ObjectMapper objectMapper;
    private final DroolsRulesEngine droolsRulesEngine;

    /** Default off. Spring sets this from {@link RampPricingProperties}. Tests may set it directly. */
    private boolean rampEnabled;

    private Clock clock = Clock.systemUTC();
    private QuantityPooling quantityPooling;

    // Startup configuration only. Each calculation carries its own selection, including historical replay.
    private static final String WATERFALL_TOTALS_VERSION = "opencrm.pricing.waterfall.totals-version";
    private int waterfallTotalsVersion = 1;

    @Autowired
    void applyWaterfallTotalsVersion(Environment environment) {
        applyWaterfallTotalsVersion(environment.getProperty(WATERFALL_TOTALS_VERSION, "v1"));
    }

    void applyWaterfallTotalsVersion(String version) {
        waterfallTotalsVersion = switch (version) {
            case "v1" -> 1;
            case "v2" -> 2;
            default -> throw new IllegalArgumentException(WATERFALL_TOTALS_VERSION + " must be v1 or v2");
        };
    }

    @Autowired
    public void setQuantityPooling(QuantityPooling quantityPooling) {
        this.quantityPooling = quantityPooling;
    }

    /** Pin this to the recorded execution instant when replaying with recorded dependencies. */
    @Autowired
    public void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** DRG-311: cap on the stored, compressed calculation trace. */
    private int maxTraceCompressedBytes = CalculationTraceCodec.DEFAULT_MAX_COMPRESSED_BYTES;

    @Autowired(required = false)
    void applyTraceProperties(CalculationTraceProperties properties) {
        if (properties != null) {
            setMaxTraceCompressedBytes(properties.getMaxCompressedBytes());
        }
    }

    /** Validated against the codec's bounds, so a bad setting fails at startup rather than on the first execute. */
    public void setMaxTraceCompressedBytes(int maxTraceCompressedBytes) {
        new CalculationTraceCodec(objectMapper, maxTraceCompressedBytes); // throws when out of bounds
        this.maxTraceCompressedBytes = maxTraceCompressedBytes;
    }

    private int maxPeriods = 36;
    private int migrationWindowMonths = 12;

    private final RampPeriodPricer rampPeriodPricer = new RampPeriodPricer();

    // ---- DRG-438 margin hook (1/3): configuration. Null stage = placeholder, today's behaviour. ----
    private MarginStage marginStage;

    @Autowired
    void applyMarginProperties(MarginProperties properties, CostBasisMarginEvaluator evaluator) {
        if (properties != null) {
            setMarginConfiguration(properties.getSource(), evaluator);
        }
    }

    /** Selects the margin source. {@code cost-basis} needs an evaluator. Placeholder is the default (ADR-023 D-06). */
    public void setMarginConfiguration(MarginSource source, CostBasisMarginEvaluator evaluator) {
        if (source == MarginSource.COST_BASIS) {
            if (evaluator == null) {
                throw new IllegalStateException("opencrm.pricing.margin.source=cost-basis needs a CostBasisMarginEvaluator");
            }
            this.marginStage = new MarginStage(evaluator, auditLogRepository, objectMapper);
        } else {
            this.marginStage = null;
        }
    }
    // ---- end margin hook (1/3) ----

    @Autowired
    void applyMigrationProperties(MigrationWindowProperties properties) {
        this.migrationWindowMonths = properties.getMigrationWindowMonths();
    }

    @Autowired
    void applyRampProperties(RampPricingProperties properties) {
        if (properties == null) {
            return;
        }
        this.rampEnabled = properties.isEnabled();
        this.maxPeriods = properties.getMaxPeriods();
    }

    public void setRampEnabled(boolean rampEnabled) {
        this.rampEnabled = rampEnabled;
    }

    /** Null while {@code opencrm.pricing.line-rules.enabled} is false: turning it on changes quoted prices. */
    private LineFactRuleStage lineFactRuleStage;
    private PolicyRegistry policyRegistry;
    private PolicyCompiler policyCompiler;

    @Autowired
    public void setManagedPolicy(PolicyRegistry registry, PolicyCompiler compiler) {
        this.policyRegistry = registry;
        this.policyCompiler = compiler;
    }

    @Autowired
    public void setLineRulesEnabled(@Value("${opencrm.pricing.line-rules.enabled:false}") boolean enabled) {
        this.lineFactRuleStage = enabled ? new LineFactRuleStage() : null;
    }

    /** Optional unified contracted-price lookup shared across execute(), simulate(), and simulateBulk() (DRG-1030). */
    private ContractedPriceLookup contractedPriceLookup;

    @Autowired(required = false)
    public void setContractedPriceLookup(ContractedPriceLookup contractedPriceLookup) {
        this.contractedPriceLookup = contractedPriceLookup;
    }

    /** Shared V23 migration credit consumption ledger enforced on hybrid migration flows (DRG-573 / DRG-1026). */
    private MigrationCreditConsumptionLedger migrationCreditConsumptionLedger;

    @Autowired(required = false)
    public void setMigrationCreditConsumptionLedger(MigrationCreditConsumptionLedger migrationCreditConsumptionLedger) {
        this.migrationCreditConsumptionLedger = migrationCreditConsumptionLedger;
    }

    /**
     * Execute pricing with full audit trail.
     */
    public PricingResult execute(PricingContext context) {
        return executeInternal(context, true, null, Map.of(), Run.live(clock, null, waterfallTotalsVersion));
    }

    /**
     * Execute pricing, first letting the caller reject the resolved price sources.
     */
    public PricingResult execute(PricingContext context, ResolvedPriceCheck priceCheck) {
        return executeInternal(context, true, priceCheck, Map.of(), Run.live(clock, null, waterfallTotalsVersion));
    }

    /**
     * As above, pricing each flat line of a listed product from the account's contracted unit price instead of its
     * list price. The caller resolves the prices; ramp lines are unaffected.
     */
    public PricingResult execute(PricingContext context, ResolvedPriceCheck priceCheck,
                                 Map<String, ContractedUnitPrice> contractedPrices) {
        return execute(context, priceCheck, contractedPrices, null);
    }

    /**
     * As above, recording the request's configuration hash with the calculation trace (DRG-311). The hash labels
     * the trace only; it does not change the price.
     */
    public PricingResult execute(PricingContext context, ResolvedPriceCheck priceCheck,
                                 Map<String, ContractedUnitPrice> contractedPrices, String configurationHash) {
        return executeInternal(context, true, priceCheck, contractedPrices,
                Run.live(clock, configurationHash, waterfallTotalsVersion));
    }

    /**
     * Explicit authorized settlement path for hybrid migration credits (DRG-573 / DRG-1026).
     *
     * <p>Ordinary {@link #execute} performs live read-only ledger checks without burning credits so draft
     * quote repricing cannot prematurely exhaust credits. Only this explicit settlement entry point atomically
     * claims credits once alongside audit persistence, requiring {@code Admin} authority, verified JWT tenant
     * and actor identity, explicit {@code creditRef}, and actual distinct {@code sourceContractId} and
     * {@code targetContractId} contract evidence.</p>
     */
    public PricingResult executeAndSettleMigrationCredits(PricingContext context) {
        return executeAndSettleMigrationCredits(context, null, Map.of(), null);
    }

    /**
     * As {@link #executeAndSettleMigrationCredits(PricingContext)}, with optional price check, contracted prices,
     * and configuration hash.
     */
    public PricingResult executeAndSettleMigrationCredits(
            PricingContext context,
            ResolvedPriceCheck priceCheck,
            Map<String, ContractedUnitPrice> contractedPrices,
            String configurationHash) {
        return executeInternal(context, true, priceCheck, contractedPrices,
                Run.liveSettlement(clock, configurationHash, waterfallTotalsVersion));
    }

    /**
     * ReplayCalculation (DRG-311): re-runs a recorded calculation from its trace. The price book resolution and
     * contracted prices are the recorded ones and the clock is pinned to the recorded instant; customer, catalog
     * products and rules are read as they are now (their recorded identity is the trace's procedure version). No
     * resolved-price check runs and no audit row is written, so a replay never looks like a live pricing.
     */
    @Transactional(readOnly = true)
    public ReplayedCalculation replay(CalculationTrace trace) {
        if (trace == null || !trace.replayable()) {
            throw new BusinessException("The recorded calculation trace has no replayable body",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        if (trace.traceVersion() != 1 && trace.traceVersion() != 2) {
            throw new BusinessException("Unsupported calculation trace version",
                    HttpStatus.UNPROCESSABLE_CONTENT, "TRACE_NOT_REPLAYABLE");
        }
        ZoneId zone = trace.zone() == null ? java.time.ZoneOffset.UTC : ZoneId.of(trace.zone());
        Run run = Run.replay(Clock.fixed(trace.pricedAt(), zone), trace.priceBook(), trace.traceVersion());
        PricingResult result = executeInternal(trace.context(), false, null,
                trace.contractedPrices() == null ? Map.of() : trace.contractedPrices(), run);
        if (QuantityPooling.requested(trace.context()) && !poolHashes(trace.result()).equals(poolHashes(result))) {
            throw poolReplayMismatch();
        }
        return new ReplayedCalculation(result, TraceVersions.procedureVersion(run.ruleSet, run.rules));
    }

    /** Replay may reorder lines, but each stable ID must have exactly one input hash on both sides. */
    private static Map<String, String> poolHashes(PricingResult result) {
        var lines = result.getLineResults();
        if (lines == null || lines.isEmpty()) throw poolReplayMismatch();
        Map<String, String> hashes = new HashMap<>();
        for (PricingLineResult line : lines) {
            var evidence = line == null ? null : line.getPool();
            if (evidence == null || evidence.lineId() == null || evidence.lineId().isBlank()
                    || evidence.inputHash() == null || evidence.inputHash().isBlank()) {
                throw poolReplayMismatch();
            }
            if (hashes.put(evidence.lineId(), evidence.inputHash()) != null) throw poolReplayMismatch();
        }
        return hashes;
    }

    private static BusinessException poolReplayMismatch() {
        return new BusinessException("Recorded pool inputs have changed", "POOL_REPLAY_MISMATCH");
    }

    /** A replayed result and the procedure version (today's active rules) it ran under. */
    public record ReplayedCalculation(PricingResult result, String procedureVersion) {
    }

    /**
     * Per-call execution state: the clock, the replayed price book when replaying, and what the calculation used,
     * for the trace.
     */
    private static final class Run {
        final Clock clock;
        final String configurationHash;
        final boolean replay;
        final boolean settleMigrationCredits;
        final ResolveBatchResponse recordedPriceBook;
        final int waterfallTotalsVersion;
        Instant startedAt;
        ResolveBatchResponse priceBook;
        RuleSet ruleSet;
        List<Rule> rules = List.of();
        Map<String, ContractedUnitPrice> contractedPrices = Map.of();
        // Both halves of an authorized preview use the same commercial inputs and as-of clock.
        Customer customer;
        Map<String, PricingProduct> products;
        PolicyRevision published;
        PolicyRevision candidate;

        private Run(Clock clock, String configurationHash, boolean replay, boolean settleMigrationCredits,
                    ResolveBatchResponse recordedPriceBook, int waterfallTotalsVersion) {
            this.clock = clock;
            this.configurationHash = configurationHash;
            this.replay = replay;
            this.settleMigrationCredits = settleMigrationCredits;
            this.recordedPriceBook = recordedPriceBook;
            this.waterfallTotalsVersion = waterfallTotalsVersion;
        }

        static Run live(Clock clock, String configurationHash, int waterfallTotalsVersion) {
            return new Run(clock, configurationHash, false, false, null, waterfallTotalsVersion);
        }

        static Run liveSettlement(Clock clock, String configurationHash, int waterfallTotalsVersion) {
            return new Run(clock, configurationHash, false, true, null, waterfallTotalsVersion);
        }

        static Run replay(Clock clock, ResolveBatchResponse recordedPriceBook, int waterfallTotalsVersion) {
            return new Run(clock, null, true, false, recordedPriceBook, waterfallTotalsVersion);
        }
    }

    record PolicyComparison(PricingResult baseline, PricingResult candidate, boolean matched) {}

    /** Only the authorized comparison controller can supply a preview. No draft selector exists on PricingContext. */
    @Transactional(readOnly = true)
    PolicyComparison comparePolicy(PricingContext context, PolicyRevision revision) {
        Run run = Run.live(Clock.fixed(clock.instant(), clock.getZone()), null, waterfallTotalsVersion);
        // Rules and churn stamping can mutate a context. Isolate both simulations from each other and the request.
        var baseline = executeInternal(objectMapper.convertValue(context, PricingContext.class), false, null, Map.of(), run);
        if (run.published != null && policyRegistry.wouldBeShadowed(revision, run.published)) {
            return new PolicyComparison(baseline, baseline, false);
        }
        run.candidate = Objects.requireNonNull(revision);
        var candidate = executeInternal(objectMapper.convertValue(context, PricingContext.class), false, null, Map.of(), run);
        if (candidate.getLineResults() == null || candidate.getLineResults().isEmpty()) {
            throw new BusinessException("At least one priced line is required", "INVALID_CONTEXT");
        }
        boolean matched = false;
        for (var line : candidate.getLineResults()) {
            if (line.getMetadata() == null) continue;
            // Scope and window skips are quote-wide. An out-of-scope control retains the current pricing.
            Object skip = line.getMetadata().get("policySkipReason");
            if ("SCOPE".equals(skip) || "OUT_OF_WINDOW".equals(skip)) {
                return new PolicyComparison(baseline, baseline, false);
            }
            matched |= line.getMetadata().get("policyRule") != null;
        }
        return new PolicyComparison(baseline, candidate, matched);
    }

    /**
     * Simulate pricing without persisting audit log.
     */
    @Transactional(readOnly = true)
    public PricingResult simulate(PricingContext context) {
        log.debug("Simulating pricing for customer: {}", context.getCustomerExternalId());
        return executeInternal(context, false, null, Map.of(), Run.live(clock, null, waterfallTotalsVersion));
    }

    /**
     * As {@link #simulate(PricingContext)}, first letting the caller reject the resolved price sources.
     */
    @Transactional(readOnly = true)
    public PricingResult simulate(PricingContext context, ResolvedPriceCheck priceCheck) {
        return executeInternal(context, false, priceCheck, Map.of(), Run.live(clock, null, waterfallTotalsVersion));
    }

    /**
     * As {@link #simulate(PricingContext, ResolvedPriceCheck)}, with explicit contracted prices (DRG-1030).
     */
    @Transactional(readOnly = true)
    public PricingResult simulate(PricingContext context, ResolvedPriceCheck priceCheck,
                                  Map<String, ContractedUnitPrice> contractedPrices) {
        return executeInternal(context, false, priceCheck,
                contractedPrices == null ? Map.of() : contractedPrices, Run.live(clock, null, waterfallTotalsVersion));
    }

    /**
     * Simulate multiple pricing contexts in one request.
     */
    @Transactional(readOnly = true)
    public BulkPricingSimulationResponse simulateBulk(List<PricingContext> contexts) {
        return simulateBulk(contexts, null, Map.of());
    }

    /**
     * Simulate multiple pricing contexts with optional price check and explicit contracted prices (DRG-1030).
     */
    @Transactional(readOnly = true)
    public BulkPricingSimulationResponse simulateBulk(List<PricingContext> contexts,
                                                      ResolvedPriceCheck priceCheck,
                                                      Map<String, ContractedUnitPrice> contractedPrices) {
        if (contexts == null || contexts.isEmpty()) {
            throw new BusinessException("At least one pricing context is required", "INVALID_CONTEXT");
        }

        List<PricingResult> results = contexts.stream()
                .map(context -> {
                    try {
                        if (context == null) {
                            throw new BusinessException("Pricing context cannot be null", "INVALID_CONTEXT");
                        }
                        return simulate(context, priceCheck, contractedPrices);
                    } catch (BusinessException error) {
                        String message = error.getErrorCode() == null
                                ? error.getMessage()
                                : error.getErrorCode() + ": " + error.getMessage();
                        return PricingResult.builder()
                                .success(false)
                                .errorMessage(message)
                                .build();
                    }
                })
                .toList();

        int successful = (int) results.stream().filter(pricingResult -> pricingResult.isSuccess()).count();
        long totalExecutionTime = results.stream()
                .map(pricingResult -> pricingResult.getExecutionTimeMs())
                .filter(value -> value != null)
                .reduce(0L, (left, right) -> Long.sum(left, right));

        return BulkPricingSimulationResponse.builder()
                .totalRequests(results.size())
                .successfulRequests(successful)
                .failedRequests(results.size() - successful)
                .totalExecutionTimeMs(totalExecutionTime)
                .results(results)
                .build();
    }

    /**
     * Get audit trail for a quote.
     */
    @Transactional(readOnly = true)
    public List<PricingAuditLog> getAuditTrail(String quoteExternalId) {
        log.debug("Fetching audit trail for quote: {}", quoteExternalId);
        return auditLogRepository.findByQuoteExternalIdOrderByExecutedAtDesc(quoteExternalId);
    }

    private PricingResult executeInternal(PricingContext context, boolean persistAudit,
                                          ResolvedPriceCheck priceCheck,
                                          Map<String, ContractedUnitPrice> contractedPrices, Run run) {
        Clock clock = run.clock;
        run.startedAt = clock.instant();
        long startTime = run.startedAt.toEpochMilli();

        try {
            if (run.settleMigrationCredits) {
                requireMigrationSettlementAuthority();
            }
            // 1. Validate context
            contextValidator.validate(context);
            boolean scheduled = requestsRamp(context);
            if (scheduled && !rampEnabled) {
                throw new BusinessException(
                        "A ramp schedule cannot be priced while opencrm.pricing.ramp.enabled is false",
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "RAMP_NOT_SUPPORTED");
            }

            // 2. Look up Customer
            boolean pooling = QuantityPooling.requested(context);
            boolean preview = run.candidate != null;
            Customer customer = preview ? run.customer : customerRepository.findByExternalIdAndDeletedFalse(context.getCustomerExternalId())
                    .orElseThrow(() -> pooling ? PooledQuote.miss() : new ResourceNotFoundException(
                            "Customer with external ID: " + context.getCustomerExternalId()));
            run.customer = customer;
            PoolSchedule poolPolicy = null;
            if (pooling) {
                if (quantityPooling == null || (!run.replay && contractedPrices != null && !contractedPrices.isEmpty())) {
                    throw new BusinessException("Pool pricing requires server-resolved terms", "INVALID_QUANTITY_POOL");
                }
                poolPolicy = quantityPooling.policy(context, customer);
            }

            // 3. Find active RuleSet
            LocalDate pricingDate = context.getPricingDate() != null ? context.getPricingDate() : LocalDate.now(clock);
            if (!pooling && !preview) {
                run.contractedPrices = resolveEffectiveContractedPrices(context, pricingDate, contractedPrices, run);
            }
            String segment = customer.getSegment() == null ? null : customer.getSegment().name();
            String dealType = exactDealType(context) == null ? context.getSubscriptionType() : exactDealType(context);
            PolicyRevision policy = run.candidate;
            if (!preview && lineFactRuleStage != null && policyRegistry != null) {
                policy = policyRegistry.resolve(pricingDate, context.getRegion(), segment, dealType).orElse(null);
                run.published = policy;
            }
            LocalDate periodAnchorDate = context.getTermStartDate() != null
                    ? context.getTermStartDate()
                    : pricingDate;
            if (!preview) {
                run.ruleSet = ruleSetRepository.findByStatusAndEffectiveDateLessThanEqualAndDeletedFalse(
                        RuleSetStatus.ACTIVE, pricingDate).stream().findFirst().orElse(null);
                if (run.ruleSet != null) {
                    run.rules = ruleRepository.findByRuleSetIdAndStatusAndDeletedFalseOrderByPriorityDesc(
                            run.ruleSet.getId(), RuleStatus.ACTIVE);
                }
                var productsToResolve = new LinkedHashSet<String>();
                Set<String> productIds = new HashSet<>();
                for (PricingLineRequest line : context.getLineItems()) {
                    productIds.add(line.getProductExternalId());
                    if (line.getListPriceOverride() == null) productsToResolve.add(line.getProductExternalId());
                }
                // A replay uses the recorded resolution, never today's price book (DRG-311).
                run.priceBook = run.replay
                        ? (run.recordedPriceBook != null ? run.recordedPriceBook
                                : ResolveBatchResponse.builder().entries(Map.of()).build())
                        : priceBookResolutionClient.resolveBatch(context.getRegion(), new ArrayList<>(productsToResolve));
                // Catalog classifications are authoritative even for resolved price book entries.
                run.products = new HashMap<>();
                for (PricingProduct product : pricingProductRepository.findByExternalIdInAndDeletedFalse(productIds)) {
                    run.products.put(product.getExternalId(), product);
                }
            }
            RuleSet ruleSet = run.ruleSet;
            List<Rule> activeRules = run.rules;
            ResolveBatchResponse priceBookBatch = run.priceBook;
            Map<String, PricingProduct> fallbackProducts = run.products;

            if (priceCheck != null) {
                priceCheck.check(priceBookBatch, fallbackProducts);
            }

            PoolPlan pool = null;
            if (poolPolicy != null) {
                pool = quantityPooling.resolve(context, poolPolicy, fallbackProducts, priceBookBatch,
                        TraceVersions.procedureVersion(ruleSet, activeRules), run.replay ? contractedPrices : null, objectMapper);
                run.contractedPrices = pool.contracts();
            }

            HybridMigrationPolicy migrationPolicy = new HybridMigrationPolicy(
                    migrationWindowMonths, migrationCreditConsumptionLedger);
            HybridMigrationPolicy.Plan migrationPlan = migrationPolicy.prepare(context, fallbackProducts, priceBookBatch);

            // 6. Initialize line results with list prices
            List<PricingLineResult> lineResults = new ArrayList<>();
            for (PricingLineRequest lineRequest : context.getLineItems()) {
                PricingProduct authoritativeProduct = fallbackProducts.get(lineRequest.getProductExternalId());
                BigDecimal listPrice = getListPrice(lineRequest, priceBookBatch, fallbackProducts);
                List<PricedPeriod> validatedPeriods = hasSchedule(lineRequest)
                        ? rampPeriodPricer.price(
                                lineRequest,
                                listPrice,
                                context.getDurationInMonths(),
                                maxPeriods,
                                periodAnchorDate)
                        : null;
                if (validatedPeriods != null) {
                    String actualType = authoritativeProduct != null && authoritativeProduct.getProductType() != null
                            ? authoritativeProduct.getProductType().name() : null;
                    Set<String> fixedTypes = Set.of("SAAS_SEAT_NAMED", "SAAS_SEAT_CONCURRENT", "ONPREM_SUPPORT", "HYBRID_MIGRATION_RAMP");
                    Set<String> genericKinds = Set.of("PRODUCT", "SERVICE", "SUBSCRIPTION");
                    if (actualType == null || !fixedTypes.contains(actualType)
                            || (!genericKinds.contains(Objects.toString(lineRequest.getLineItemType(), ""))
                            && !actualType.equals(lineRequest.getLineItemType()))) {
                        throw new BusinessException("Scheduled reusable rates require an authoritative fixed recurring product and matching line kind",
                                HttpStatus.UNPROCESSABLE_CONTENT, "RAMP_SCHEDULE_INVALID");
                    }
                }
                Map<String, Object> serverMetadata = new HashMap<>();
                if (lineRequest.getMetadata() != null) serverMetadata.putAll(lineRequest.getMetadata());
                serverMetadata.remove("authoritativeProductType");
                serverMetadata.keySet().removeIf(key -> key != null && key.startsWith("policy"));

                PricingLineResult lineResult = PricingLineResult.builder()
                        .productExternalId(lineRequest.getProductExternalId())
                        .lineItemType(lineRequest.getLineItemType())
                        .quantity(lineRequest.getQuantity())
                        .listPrice(listPrice)
                        .unitPrice(listPrice)
                        .discountRate(BigDecimal.ZERO)
                        .discountAmount(BigDecimal.ZERO)
                        .surchargeAmount(BigDecimal.ZERO)
                        .finalPrice(listPrice.multiply(BigDecimal.valueOf(lineRequest.getQuantity())))
                        .explanationCodes(new ArrayList<>())
                        .metadata(serverMetadata)
                        .build();

                ContractedUnitPrice contracted = run.contractedPrices.get(lineRequest.getProductExternalId());
                if (contracted != null && !hasSchedule(lineRequest)) {
                    // Applied before rules; FINAL vs BASE enforcement runs after rules (DRG-1027).
                    lineResult.setUnitPrice(contracted.unitPrice());
                    lineResult.setFinalPrice(contracted.unitPrice()
                            .multiply(BigDecimal.valueOf(lineRequest.getQuantity())));
                }

                if (validatedPeriods != null) {
                    List<PricedPeriod> periods = validatedPeriods;
                    lineResult.setPricedPeriods(periods);
                    PricedPeriod first = periods.get(0);
                    lineResult.setUnitPrice(first.getNetUnitPrice());
                    lineResult.setFinalPrice(first.getNetMonthly());
                    lineResult.setDiscountRate(first.getDiscountRate());
                    lineResult.setDiscountAmount(listPrice.subtract(first.getNetUnitPrice())
                            .multiply(BigDecimal.valueOf(first.getQuantity()))
                            .setScale(2, RoundingMode.HALF_UP));
                }

                lineResults.add(lineResult);
            }

            if (pool != null) pool.apply(lineResults);
            // 7-10. Convert to Drools facts, build RuleExecutionContext, execute rules
            if (!activeRules.isEmpty()) {
                List<RuleDefinition> ruleDefinitions = activeRules.stream()
                    .map(rule -> RuleDefinition.builder()
                        .id(String.valueOf(rule.getId()))
                        .name(rule.getName())
                        .description(rule.getDescription())
                        .content(rule.getContent())
                        .priority(rule.getPriority())
                        .ruleType(rule.getRuleType() != null ? rule.getRuleType().name() : null)
                        .conditionGroup(rule.getConditionGroup())
                        .actionSet(rule.getActionSet())
                        .conflictPolicy(rule.getConflictPolicy())
                        .explanationCode(rule.getExplanationCode())
                        .build())
                    .toList();
                RuleExecutionContext ruleContext = RuleExecutionContext.builder()
                    .ruleSetId(ruleSet != null ? String.valueOf(ruleSet.getId()) : null)
                    .engineType(RulesEngineType.DROOLS)
                    .build();
                ruleContext.getFacts().add(customer);
                ruleContext.getFacts().add(context);
                ruleContext.getFacts().addAll(lineResults);
                try {
                    RuleExecutionResult ruleResult = droolsRulesEngine.execute(ruleContext, ruleDefinitions);
                    log.info("Executed {} rules (fired {}) for customer {}",
                        activeRules.size(), ruleResult.getRulesFired(), customer.getExternalId());
                } catch (Exception ex) {
                    log.error("Rule execution failed for customer {}: {}",
                        customer.getExternalId(), ex.getMessage(), ex);
                    throw new BusinessException("Pricing rule execution failed", "RULE_EXECUTION_ERROR");
                }
            } else {
                log.info("No active rules to execute for customer {}", customer.getExternalId());
            }

            if (policy != null) {
                // A contract at exactly list is still a contract. The compiler also skips schedules, pools
                // and lines already adjusted in the main pass.
                for (PricingLineResult line : lineResults) {
                    line.setContractedPrice(run.contractedPrices.get(line.getProductExternalId()));
                }
                var scope = PricingContext.builder().pricingDate(pricingDate).currency(context.getCurrency())
                        .quoteExternalId(context.getQuoteExternalId()).durationInMonths(context.getDurationInMonths())
                        .region(context.getRegion()).subscriptionType(dealType).build();
                policyCompiler.apply(policy.definition(), policy.version(), scope, segment, lineResults, droolsRulesEngine);
            } else if (lineFactRuleStage != null) {
                lineFactRuleStage.apply(context, lineResults, activeRules, droolsRulesEngine);
            }
            enforceContractedPriceModes(lineResults, run.contractedPrices, activeRules);
            // Retain rule annotations, but only named released adjustments can change a pinned price.
            if (pool != null) pool.apply(lineResults);
            // 11. Calculate FinancialMetrics
            PricingResult result = PricingResult.builder()
                    .success(true)
                    .lineResults(lineResults)
                    .explanationCodes(new ArrayList<>())
                    .approvalState("APPROVED")
                    .build();

            HybridMigrationPolicy.CreditConsumptionContext migrationPreCheckContext = run.replay
                    ? null
                    : buildMigrationCreditContext(false);
            migrationPolicy.apply(migrationPlan, lineResults, migrationPreCheckContext);
            FinancialMetrics metrics = metricsCalculator.calculate(result, context.getDurationInMonths(), customer);
            result.setFinancialMetrics(metrics);
            // Customer churn is authoritative. A request value cannot choose the 8% or 3% branch.
            stampRenewalChurn(context, customer);
            com.opencrm.pricing.ramp.PeriodGovernance renewalGovernance = new com.opencrm.pricing.ramp.PeriodGovernance();
            if (requestsRamp(context)) {
                List<RuleDefinition> governanceRules = activeRules.stream().map(rule -> RuleDefinition.builder()
                        .id(String.valueOf(rule.getId())).name(rule.getName()).content(rule.getContent())
                        .priority(rule.getPriority()).ruleType(rule.getRuleType() == null ? null : rule.getRuleType().name())
                        .conditionGroup(rule.getConditionGroup()).actionSet(rule.getActionSet())
                        .conflictPolicy(rule.getConflictPolicy()).explanationCode(rule.getExplanationCode()).build()).toList();
                renewalGovernance.evaluate(
                        context, result, droolsRulesEngine, fallbackProducts, governanceRules, migrationPlan);
            } else {
                renewalGovernance.applyRenewalUpliftDefaults(context, lineResults, droolsRulesEngine);
            }

            // ---- DRG-438 margin hook (2/3): cost-basis margin and governance. Skipped under placeholder. ----
            MarginAssessment marginAssessment = marginStage == null ? null
                    : marginStage.apply(context, result, lineResults, fallbackProducts, metrics, metricsCalculator,
                    droolsRulesEngine, run.replay ? LocalDate.now(clock) : null);
            // ---- end margin hook (2/3) ----
            if (pool != null) pool.govern(result);

            // Stamp after mutable rule/governance execution; caller or configured facts cannot mint authority.
            for (PricingLineResult lineResult : lineResults) {
                Map<String, Object> metadata = new HashMap<>();
                if (lineResult.getMetadata() != null) metadata.putAll(lineResult.getMetadata());
                metadata.remove("authoritativeProductType");
                if (policy == null) metadata.keySet().removeIf(key -> key != null && key.startsWith("policy"));
                PricingProduct authoritativeProduct = fallbackProducts.get(lineResult.getProductExternalId());
                if (authoritativeProduct != null && authoritativeProduct.getProductType() != null)
                    metadata.put("authoritativeProductType", authoritativeProduct.getProductType().name());
                lineResult.setMetadata(metadata);
                lineResult.setContractedPrice(lineResult.getPricedPeriods() == null
                        ? run.contractedPrices.get(lineResult.getProductExternalId()) : null);
            }

            // 12. Build PricingWaterfall
            // Compare halves share a Run, but only one may have applied a managed policy.
            boolean managed = lineResults.stream().anyMatch(line -> WaterfallAttribution.revision(line) != null);
            boolean extendFlat = run.waterfallTotalsVersion == 2 && !scheduled && !pooling
                    && policy == null && !managed
                    && lineResults.stream().noneMatch(line -> line.getPricedPeriods() != null || line.getPool() != null);
            int effectiveTotalsVersion = extendFlat ? 2 : 1;
            PricingWaterfall waterfall = buildWaterfall(lineResults, managed, extendFlat);
            appendRenewalExplanation(waterfall, lineResults);
            result.setWaterfall(waterfall);
            waterfall.setApprovalState(result.getApprovalState());
            for (String code : waterfall.getExplanationCodes()) {
                if (!result.getExplanationCodes().contains(code)) result.getExplanationCodes().add(code);
            }

            long executionTime = Math.max(0L, clock.millis() - startTime);
            result.setExecutionTimeMs(executionTime);

            // 13. Persist audit log for execute mode; settle migration credits atomically ONLY on explicit
            // authorized settlement (never during ordinary repricing, simulations, previews, or historical replay).
            if (persistAudit && !run.replay && !preview) {
                if (run.settleMigrationCredits) {
                    migrationPolicy.consumeAppliedCredits(
                            migrationPlan, lineResults, buildMigrationCreditContext(true));
                }
                persistAuditLog(context, result, ruleSet, executionTime, marginAssessment, run, effectiveTotalsVersion);
            }

            return result;

        } catch (BusinessException e) {
            throw e; // Let GlobalExceptionHandler map to proper HTTP status
        } catch (Exception e) {
            log.error("Unexpected error during pricing execution for customer {}: {}",
                    context.getCustomerExternalId(), e.getMessage(), e);
            throw new BusinessException(
                    "An unexpected error occurred during pricing calculation",
                    "PRICING_EXECUTION_ERROR");
        }
    }

    private HybridMigrationPolicy.CreditConsumptionContext buildMigrationCreditContext(boolean persistConsumption) {
        String tenantId = resolveVerifiedTenantId();
        String actorId = resolveVerifiedActorId();
        // Never fabricate source/target contract IDs from customerExternalId or quoteExternalId:
        // persistent settlement claims must carry actual sourceContractId/targetContractId contract evidence.
        return new HybridMigrationPolicy.CreditConsumptionContext(
                tenantId, actorId, null, null, persistConsumption);
    }

    private static void requireMigrationSettlementAuthority() {
        String adminAuthority = com.opencrm.security.web.EntraRoleAuthorities.authorityFor("Admin");
        boolean authorized = com.opencrm.security.SecurityUtils.getCurrentCaller()
                .map(caller -> caller.hasAuthority(adminAuthority))
                .orElse(false);
        if (!authorized) {
            throw new BusinessException(
                    "Admin authority is required to settle migration credits",
                    HttpStatus.FORBIDDEN,
                    MigrationCreditConsumptionLedger.ERR_SETTLEMENT_FORBIDDEN);
        }
    }

    private static String resolveVerifiedTenantId() {
        org.springframework.security.core.Authentication authentication =
                org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
                && jwt.isAuthenticated()) {
            String tid = jwt.getToken().getClaimAsString("tid");
            if (tid != null && !tid.isBlank()) {
                return tid.trim();
            }
        }
        return null;
    }

    private static String resolveVerifiedActorId() {
        return com.opencrm.security.SecurityUtils.getCurrentCaller()
                .filter(caller -> !(caller instanceof com.opencrm.security.Caller.Service svc)
                        || (svc.clientId() != null && !svc.clientId().isBlank()))
                .map(caller -> caller.actorId())
                .filter(id -> !MigrationCreditConsumptionLedger.isForbiddenActor(id))
                .map(String::trim)
                .orElse(null);
    }

    private Map<String, ContractedUnitPrice> resolveEffectiveContractedPrices(
            PricingContext context,
            LocalDate pricingDate,
            Map<String, ContractedUnitPrice> callerSupplied,
            Run run) {
        if (callerSupplied != null && !callerSupplied.isEmpty()) {
            return callerSupplied;
        }
        if (run.replay || contractedPriceLookup == null || context.getCurrency() == null
                || context.getCurrency().isBlank()) {
            return Map.of();
        }
        Map<String, ContractedUnitPrice> resolved = new HashMap<>();
        for (PricingLineRequest lineRequest : context.getLineItems()) {
            if (!hasSchedule(lineRequest)) {
                contractedPriceLookup.find(
                                context.getCustomerExternalId(),
                                lineRequest.getProductExternalId(),
                                context.getCurrency(),
                                pricingDate)
                        .ifPresent(dto -> resolved.put(
                                lineRequest.getProductExternalId(),
                                new ContractedUnitPrice(
                                        dto.unitPrice(),
                                        dto.id(),
                                        dto.applicationMode(),
                                        dto.allowedAdjustments())));
            }
        }
        return resolved;
    }

    /**
     * Enforces DRG-1027 FINAL vs explicit BASE semantics after rule evaluation so execute(), simulate(),
     * and simulateBulk() behave identically.
     */
    private static void enforceContractedPriceModes(
            List<PricingLineResult> lineResults,
            Map<String, ContractedUnitPrice> contractedPrices,
            List<Rule> activeRules) {
        for (PricingLineResult line : lineResults) {
            if (line.getPricedPeriods() != null) {
                continue;
            }
            ContractedUnitPrice contracted = contractedPrices.get(line.getProductExternalId());
            if (contracted == null || contracted.applicationMode() == null) {
                continue;
            }
            BigDecimal contractedTotal = contracted.unitPrice().multiply(BigDecimal.valueOf(line.getQuantity()));
            if (contracted.applicationMode() == ContractedPriceApplicationMode.FINAL) {
                boolean resetFlag = line.getMetadata() != null
                        && Boolean.TRUE.equals(line.getMetadata().get("resetToList"));
                boolean resetToListPrice = line.getListPrice() != null
                        && contracted.unitPrice().compareTo(line.getListPrice()) != 0
                        && line.getUnitPrice() != null
                        && line.getUnitPrice().compareTo(line.getListPrice()) == 0;
                if (resetFlag || resetToListPrice) {
                    throw new BusinessException(
                            "Rule attempted to reset FINAL contracted price back to list for "
                                    + line.getProductExternalId(),
                            HttpStatus.UNPROCESSABLE_CONTENT,
                            "CONTRACTED_PRICE_FINAL_RESET_FORBIDDEN");
                }
                line.setUnitPrice(contracted.unitPrice());
                line.setFinalPrice(contractedTotal);
                line.setDiscountRate(BigDecimal.ZERO);
                line.setDiscountAmount(BigDecimal.ZERO);
            } else if (contracted.applicationMode() == ContractedPriceApplicationMode.BASE) {
                Set<String> allowed = contracted.allowedAdjustments().stream()
                        .filter(s -> s != null && !s.isBlank())
                        .map(s -> s.trim().toUpperCase(java.util.Locale.ROOT))
                        .collect(java.util.stream.Collectors.toSet());
                boolean anyRulePermitted = !allowed.isEmpty() && (allowed.contains("TIER_VOLUME")
                        || allowed.contains("ADJUSTMENTS")
                        || activeRules.stream().anyMatch(r ->
                                (r.getName() != null && allowed.contains(r.getName().trim().toUpperCase(java.util.Locale.ROOT)))
                                        || (r.getId() != null && allowed.contains(String.valueOf(r.getId())))));
                if (!anyRulePermitted) {
                    line.setUnitPrice(contracted.unitPrice());
                    line.setFinalPrice(contractedTotal);
                    line.setDiscountRate(BigDecimal.ZERO);
                    line.setDiscountAmount(BigDecimal.ZERO);
                }
            }
        }
    }

    private static void stampRenewalChurn(PricingContext context, Customer customer) {
        if (!"RENEWAL".equals(exactDealType(context))) return;
        Map<String, Object> metadata = new HashMap<>();
        if (context.getMetadata() != null) metadata.putAll(context.getMetadata());
        // Absence in the authoritative row must also replace caller input.
        metadata.remove("churnScore");
        if (customer != null && customer.getChurnScore() != null) {
            metadata.put("churnScore", customer.getChurnScore());
        }
        context.setMetadata(metadata);
    }

    private static String exactDealType(PricingContext context) {
        if (context.getMetadata() == null || context.getMetadata().get("dealType") == null) return null;
        return context.getMetadata().get("dealType").toString();
    }

    private static void appendRenewalExplanation(PricingWaterfall waterfall, List<PricingLineResult> lineResults) {
        boolean policy = false;
        String retention = null;
        for (PricingLineResult line : lineResults) {
            if (line.getMetadata() == null || !"RENEWAL_UPLIFT_POLICY".equals(line.getMetadata().get("renewalUpliftSource"))) continue;
            policy = true;
            Object offer = line.getMetadata().get("retentionOffer");
            if (offer != null) retention = offer.toString();
        }
        if (!policy) return;
        waterfall.getExplanationCodes().add("RENEWAL_UPLIFT_POLICY");
        if (retention != null) waterfall.getExplanationCodes().add(retention);
    }

    private static boolean requestsRamp(PricingContext context) {
        return context.getLineItems().stream().anyMatch(PricingExecutionService::hasSchedule);
    }

    private static boolean hasSchedule(PricingLineRequest lineRequest) {
        return lineRequest.getSchedule() != null && !lineRequest.getSchedule().isEmpty();
    }

    private BigDecimal getListPrice(PricingLineRequest lineRequest, ResolveBatchResponse batch, Map<String, PricingProduct> fallbackProducts) {
        if (lineRequest.getListPriceOverride() != null) {
            return lineRequest.getListPriceOverride();
        }

        ProductEntryResolveDto resolved = batch.getEntries() != null
                ? batch.getEntries().get(lineRequest.getProductExternalId())
                : null;

        if (resolved != null && resolved.isEntryMatched() && resolved.getListPrice() != null) {
            return resolved.getListPrice();
        }

        PricingProduct product = fallbackProducts.get(lineRequest.getProductExternalId());
        if (product == null) {
            throw new ResourceNotFoundException("Product with external ID: " + lineRequest.getProductExternalId());
        }

        return product.getListPrice() != null ? product.getListPrice() : BigDecimal.ZERO;
    }

    private PricingWaterfall buildWaterfall(List<PricingLineResult> lineResults, boolean managed, boolean extendFlat) {
        BigDecimal totalListPrice = lineResults.stream()
                .map(line -> extendFlat || managed || line.getPool() != null
                        ? line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity()))
                        : line.getListPrice())
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));

        BigDecimal totalFinalPrice = lineResults.stream()
                .map(pricingLineResult -> pricingLineResult.getFinalPrice())
                .reduce(BigDecimal.ZERO, (left, right) -> left.add(right));

        List<PricingWaterfallStep> steps = new ArrayList<>();
        Set<String> codes = new LinkedHashSet<>();
        BigDecimal runningPeriods = BigDecimal.ZERO;
        for (int lineIndex = 0; lineIndex < lineResults.size(); lineIndex++) {
            PricingLineResult line = lineResults.get(lineIndex);
            if (line.getPricedPeriods() == null) {
                if (managed) {
                    steps.addAll(LineWaterfall.steps(lineIndex, line, List.of()));
                    if (line.getExplanationCodes() != null) codes.addAll(line.getExplanationCodes());
                }
                continue;
            }
            for (PricedPeriod period : line.getPricedPeriods()) {
                BigDecimal amount = period.getPeriodAmount() != null ? period.getPeriodAmount() : BigDecimal.ZERO;
                runningPeriods = runningPeriods.add(amount);
                steps.add(PricingWaterfallStep.builder()
                        .stepType(WaterfallStepType.PERIOD_SELECTION)
                        .description("Period " + period.getSequence())
                        .amount(period.getGrossPeriodAmount() == null ? amount : period.getGrossPeriodAmount())
                        .runningTotal(runningPeriods.add(period.getMigrationCredit() == null ? BigDecimal.ZERO : period.getMigrationCredit()))
                        .lineIndex(lineIndex).productExternalId(line.getProductExternalId())
                        .build());
                if (period.getMigrationCredit() != null) {
                    steps.add(PricingWaterfallStep.builder().stepType(WaterfallStepType.DISCOUNT)
                            .description("One-time migration credit for period " + period.getSequence())
                            .amount(period.getMigrationCredit().negate()).runningTotal(runningPeriods)
                            .ruleId("hybrid-migration-credit")
                            .lineIndex(lineIndex).productExternalId(line.getProductExternalId()).build());
                }
            }
        }
        steps.add(PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.LIST_PRICE)
                .description("Sum of line list prices")
                .amount(totalListPrice)
                .runningTotal(totalListPrice)
                .build());
        steps.add(PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.BASE_PRICE)
                .description("Base price")
                .amount(totalListPrice)
                .runningTotal(totalListPrice)
                .build());
        steps.add(PricingWaterfallStep.builder()
                .stepType(WaterfallStepType.NET_PRICE)
                .description("Sum of line final prices")
                .amount(totalFinalPrice)
                .runningTotal(totalFinalPrice)
                .build());

        return PricingWaterfall.builder()
                .listPrice(totalListPrice)
                .basePrice(totalListPrice)
                .netPrice(totalFinalPrice)
                .steps(steps)
                .approvalState("APPROVED")
                .explanationCodes(new ArrayList<>(codes))
                .build();
    }

    private void persistAuditLog(PricingContext context, PricingResult result,
                                   RuleSet ruleSet, long executionTime, MarginAssessment marginAssessment,
                                   Run run, int effectiveTotalsVersion) {
        try {
            String inputSnapshot = objectMapper.writeValueAsString(context);
            String outputSnapshot = objectMapper.writeValueAsString(result);
            // DRG-311 CaptureTrace: the inputs replay needs, the versions, and every price element, compressed.
            String priceBookVersion = TraceVersions.priceBookVersion(run.priceBook);
            String procedureVersion = TraceVersions.procedureVersion(ruleSet, run.rules);
            CalculationTrace trace = new CalculationTrace(effectiveTotalsVersion, run.configurationHash,
                    priceBookVersion, procedureVersion, run.startedAt, run.clock.getZone().getId(), context,
                    run.priceBook, run.contractedPrices, result);
            EncodedTrace encoded = new CalculationTraceCodec(objectMapper, maxTraceCompressedBytes).encode(trace);
            if (encoded.status() != com.opencrm.pricing.execution.trace.TraceStatus.CAPTURED) {
                log.warn("TRACE_OVERFLOW: calculation trace for quote {} is {} bytes uncompressed; kept its header only",
                        context.getQuoteExternalId(), encoded.uncompressedBytes());
            }

            PricingAuditLog auditLog = PricingAuditLog.builder()
                    .quoteExternalId(context.getQuoteExternalId())
                    .customerExternalId(context.getCustomerExternalId())
                    .ruleSetId(ruleSet != null ? ruleSet.getId() : null)
                    .inputSnapshot(inputSnapshot)
                    .outputSnapshot(outputSnapshot)
                    // DRG-438 margin hook (3/3): cost-basis traces pin the cost rows used; placeholder is unchanged.
                    .waterfallTrace(marginAssessment == null ? objectMapper.writeValueAsString(result.getWaterfall())
                            : marginStage.trace(marginAssessment, result.getWaterfall()))
                    .executedAt(run.clock.instant())
                    // DRG-972: the verified token's actor, never a value from the request body. Null when there is none.
                    .executedBy(com.opencrm.security.SecurityUtils.getCurrentCaller()
                            .map(caller -> caller.actorId()).orElse(null))
                    .executionTimeMs(executionTime)
                    .configHash(run.configurationHash)
                    .priceBookVersion(priceBookVersion)
                    .procedureVersion(procedureVersion)
                    .calculationTrace(encoded.bytes())
                    .traceEncoding(encoded.encoding())
                    .traceStatus(encoded.status())
                    .traceUncompressedBytes(encoded.uncompressedBytes())
                    .traceSha256(encoded.sha256())
                    .build();

            auditLogRepository.save(auditLog);
            log.info("Persisted audit log for quote: {}", context.getQuoteExternalId());

        } catch (JsonProcessingException e) {
            log.error("AUDIT_INTEGRITY_FAILURE: Failed to serialize audit log for quote {}: {}",
                    context.getQuoteExternalId(), e.getMessage(), e);
            throw new BusinessException("Pricing audit could not be serialized", "AUDIT_PERSISTENCE_FAILED");
        } catch (Exception e) {
            log.error("AUDIT_INTEGRITY_FAILURE: Failed to persist audit log for quote {}: {}",
                    context.getQuoteExternalId(), e.getMessage(), e);
            throw new BusinessException(
                    "Pricing was calculated but the audit trail could not be saved",
                    "AUDIT_PERSISTENCE_FAILED");
        }
    }
}
