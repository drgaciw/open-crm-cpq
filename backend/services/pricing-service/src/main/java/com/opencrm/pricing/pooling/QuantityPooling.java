package com.opencrm.pricing.pooling;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.contracted.ContractedPriceLookup;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.execution.trace.TraceVersions;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.pooling.PoolSchedule.Mode;
import com.opencrm.pricing.pooling.PoolSchedule.Terms;
import com.opencrm.pricing.procedure.LineInputs;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.procedure.PricingProcedureService;
import com.opencrm.pricing.procedure.ProcedureDefinition;
import com.opencrm.pricing.procedure.ProcedureStatus;
import com.opencrm.pricing.procedure.WaterfallExecution;
import com.opencrm.pricing.procedure.WaterfallExecutor;
import com.opencrm.pricing.product.PricingProduct;
import com.opencrm.pricing.waterfall.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.*;

import static com.opencrm.pricing.procedure.ProcedureStageType.*;

/**
 * Resolves one server policy for the entire request. No quote state is kept on the singleton.
 * Registered by {@code QuantityPoolingConfiguration}: the flag-off bean is inert and does not
 * take procedure, contract, or cost collaborators.
 */
public class QuantityPooling {
    private final PoolingProperties properties;
    private final PricingProcedureService procedures;
    private final ContractedPriceLookup contracts;
    private final CostBasisLookup costs;
    private final WaterfallExecutor executor;
    /** Flag-off bean. Resolve fails closed before any collaborator or schedule is touched. */
    private final boolean inert;

    public QuantityPooling(PoolingProperties properties, PricingProcedureService procedures,
                           ContractedPriceLookup contracts, CostBasisLookup costs, WaterfallExecutor executor) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.procedures = Objects.requireNonNull(procedures, "procedures");
        this.contracts = Objects.requireNonNull(contracts, "contracts");
        this.costs = Objects.requireNonNull(costs, "costs");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.inert = false;
    }

    /**
     * Present for injection when {@code opencrm.pricing.pooling.enabled} is false.
     * Does not load schedules and does not call procedure, contract, or cost lookups.
     */
    public static QuantityPooling inert(PoolingProperties properties) {
        if (properties == null || properties.isEnabled()) {
            throw new IllegalStateException(
                    "Inert QuantityPooling requires opencrm.pricing.pooling.enabled=false");
        }
        return new QuantityPooling(properties);
    }

    private QuantityPooling(PoolingProperties properties) {
        this.properties = properties;
        this.procedures = null;
        this.contracts = null;
        this.costs = null;
        this.executor = null;
        this.inert = true;
    }

    public boolean isInert() {
        return inert;
    }

    private record Bucket(String scopeId, String agreement) {}
    private record CostKey(String sku, LocalDate effectiveOn) {}
    private record Member(PoolLine line, PricingProduct product, int quantity, BigDecimal list,
                          BigDecimal floor, UnitCost cost, ContractedUnitPrice contract, Terms terms,
                          boolean eligible, Bucket bucket) {}

    public static boolean requested(PricingContext context) {
        return context.getLineItems().stream().anyMatch(line -> line.getPool() != null);
    }

    public PoolPlan resolve(PricingContext context, Map<String, PricingProduct> catalog, ResolveBatchResponse book,
                            String rulesVersion, Map<String, ContractedUnitPrice> recorded, ObjectMapper mapper) {
        if (inert) {
            throw invalid("Quantity pooling is disabled");
        }
        PoolSchedule policy = policy(context);
        ProcedureDefinition procedure = released(policy);
        String bookVersion = TraceVersions.priceBookVersion(book);
        Map<String, ContractedUnitPrice> prices = recorded == null ? resolvePrices(context, policy) : recorded;
        List<Member> members = new ArrayList<>();
        Map<Bucket, ConcurrentQuantities> timelines = new HashMap<>();
        Map<CostKey, Optional<UnitCost>> bases = new HashMap<>();
        Set<String> ids = new HashSet<>();
        for (PricingLineRequest request : context.getLineItems()) {
            PoolLine line = request.getPool();
            if (line == null || !policy.version().equals(line.version()) || !policy.channel().equals(line.channel())
                    || blank(line.lineId()) || !ids.add(line.lineId()) || line.start() == null
                    || line.endExclusive() == null || !line.start().isBefore(line.endExclusive())
                    || request.getListPriceOverride() != null
                    || (request.getSchedule() != null && !request.getSchedule().isEmpty())) {
                throw invalid("Expected unique flat lines with a shared schedule version, channel and valid service windows");
            }
            String sku = request.getProductExternalId();
            PricingProduct product = catalog.get(sku);
            var entry = book.getEntries() == null ? null : book.getEntries().get(sku);
            if (product == null || product.getCategory() == null || blank(product.getUnitOfMeasure())
                    || book.getPriceBookId() == null || entry == null || !entry.isEntryMatched()
                    || entry.getListPrice() == null || entry.getListPrice().signum() < 0
                    || !policy.currency().equals(entry.getCurrency() == null ? book.getPriceBookCurrency() : entry.getCurrency())) {
                throw invalid("A catalog family, billing unit and matching price book entry are required");
            }
            ContractedUnitPrice price = prices.get(sku);
            Terms terms = price == null ? null : policy.terms().get(price.contractedPriceId());
            // A schedule can restrict a contract, but cannot make a FINAL line qualify as BASE.
            if (terms != null && price.applicationMode() == ContractedPriceApplicationMode.FINAL) {
                terms = new Terms(terms.agreement(), Mode.FINAL, Set.of());
            }
            String scope = switch (policy.scope()) {
                case LINE -> line.lineId();
                case BUNDLE -> line.bundleId();
                case QUOTE_GROUP -> line.groupId();
                case QUOTE -> context.getQuoteExternalId();
            };
            if (blank(scope)) throw invalid("Missing pool scope identity");
            Bucket bucket = new Bucket(scope, terms == null ? null : terms.agreement());
            BigDecimal factor = policy.unit().equals(product.getUnitOfMeasure()) ? BigDecimal.ONE
                    : policy.conversions().get(product.getUnitOfMeasure());
            boolean eligible = factor != null && (price == null || terms != null);
            var timeline = timelines.computeIfAbsent(bucket, _ -> new ConcurrentQuantities());
            if (eligible && policy.qualifiers().contains(product.getCategory())
                    && (terms == null || terms.mode() != Mode.FINAL || policy.countFinal())) {
                timeline.add(line, factor.multiply(BigDecimal.valueOf(request.getQuantity())));
            }
            UnitCost cost = bases.computeIfAbsent(new CostKey(sku, line.start()),
                            key -> costs.find(key.sku(), key.effectiveOn(), context.getPricingDate()))
                    .filter(c -> sku.equals(c.productExternalId()) && policy.currency().equals(c.currency())
                            && product.getUnitOfMeasure().equals(c.billingUnit()) && c.effectiveFrom() != null
                            && c.unitCost() != null && c.unitCost().signum() >= 0)
                    .orElse(null);
            members.add(new Member(line, product, request.getQuantity(), entry.getListPrice(), entry.getFloorPrice(),
                    cost, price, terms, eligible, bucket));
        }
        String hash = fingerprint(mapper, context, members, policy, procedure, bookVersion, rulesVersion);
        List<PoolPlan.Price> decisions = new ArrayList<>();
        for (Member member : members) {
            var peak = member.eligible() ? timelines.get(member.bucket()).during(member.line())
                    : new ConcurrentQuantities.Peak(List.of(), BigDecimal.ZERO);
            decisions.add(price(member, policy, procedure, peak, bookVersion, rulesVersion, hash));
        }
        return new PoolPlan(Map.copyOf(prices), List.copyOf(decisions));
    }

    private PoolSchedule policy(PricingContext context) {
        if (!properties.isEnabled()) throw invalid("Quantity pooling is disabled");
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt) || !jwt.isAuthenticated()
                || blank(jwt.getToken().getClaimAsString("tid"))) {
            throw new BusinessException("Verified tenant required", HttpStatus.FORBIDDEN, "POOL_TENANT_REQUIRED");
        }
        String tenant = jwt.getToken().getClaimAsString("tid");
        PoolLine first = context.getLineItems().getFirst().getPool();
        if (first == null || context.getPricingDate() == null || blank(context.getQuoteExternalId())) {
            throw invalid("Pool requests require a quote, pricing date and identities on all lines");
        }
        var matches = properties.getSchedules().stream()
                .filter(s -> s.tenantId().equals(tenant) && s.account().equals(context.getCustomerExternalId())
                        && s.currency().equals(context.getCurrency()) && s.region().equals(context.getRegion())
                        && s.channel().equals(first.channel())).toList();
        if (matches.size() != 1 || !matches.getFirst().version().equals(first.version())) {
            throw invalid("No unique active pool schedule for these inputs");
        }
        return matches.getFirst();
    }

    private ProcedureDefinition released(PoolSchedule policy) {
        var dto = procedures.get(policy.procedureKey(), policy.procedureVersion());
        if (dto.status() != ProcedureStatus.RELEASED || !policy.procedureKey().equals(dto.procedureKey())
                || dto.versionNumber() != policy.procedureVersion()
                || !dto.stages().containsAll(List.of(CONTRACTED_PRICE, TIER_VOLUME))
                || dto.stages().indexOf(CONTRACTED_PRICE) > dto.stages().indexOf(TIER_VOLUME)
                || (!policy.discounts().isEmpty() && dto.stages().indexOf(ADJUSTMENTS) < dto.stages().indexOf(TIER_VOLUME))) {
            throw invalid("A released contract-before-volume pricing procedure is required");
        }
        return new ProcedureDefinition(dto.procedureKey(), dto.versionNumber(), dto.stages());
    }

    private Map<String, ContractedUnitPrice> resolvePrices(PricingContext context, PoolSchedule policy) {
        Map<String, ContractedUnitPrice> prices = new HashMap<>();
        context.getLineItems().stream().map(PricingLineRequest::getProductExternalId).distinct().forEach(sku ->
                contracts.find(policy.account(), sku, policy.currency(), context.getPricingDate()).ifPresent(price -> {
                    Terms terms = blank(price.id()) ? null : policy.terms().get(price.id());
                    if (!policy.account().equals(price.customerExternalId()) || !sku.equals(price.productExternalId())
                            || !policy.currency().equals(price.currency()) || blank(price.id())
                            || price.unitPrice() == null || price.unitPrice().signum() < 0
                            || (terms != null && !terms.agreement().equals(price.agreementReference()))) {
                        throw invalid("Contract inputs do not match the pool schedule");
                    }
                    prices.put(sku, new ContractedUnitPrice(price.unitPrice(), price.id(),
                            price.applicationMode(), price.allowedAdjustments()));
                }));
        return prices;
    }

    private PoolPlan.Price price(Member member, PoolSchedule policy, ProcedureDefinition procedure,
                                 ConcurrentQuantities.Peak peak, String bookVersion, String rulesVersion, String hash) {
        Terms terms = member.terms();
        boolean ambiguous = member.contract() != null && terms == null;
        boolean recipient = member.eligible() && policy.recipients().contains(member.product().getCategory())
                && (terms == null || terms.mode() == Mode.BASE);
        VolumeTier tier = policy.tiers().stream()
                .filter(t -> peak.quantity().compareTo(BigDecimal.valueOf(t.fromQuantity())) >= 0)
                .findFirst().orElse(null);
        boolean apply = recipient && tier != null && (terms == null || terms.allowed().contains(tier.tierId()));
        // The executor's integer quantity selects a tier. Pass the exact qualifying threshold (normalized
        // quantities may be fractional or exceed int), take only its unit economics and extend in PoolPlan.
        int selector = apply ? tier.fromQuantity() : member.quantity();
        BigDecimal contract = member.contract() == null ? null : member.contract().unitPrice();
        BigDecimal base = contract == null ? member.list() : contract;
        String sku = member.product().getExternalId();
        WaterfallExecution result = executor.execute(procedure, new LineInputs(sku, selector, member.list(),
                contract, apply ? List.of(tier) : List.of(),
                recipient ? policy.adjustments(terms, member.contract()) : List.of(), null, null,
                member.contract() == null ? null : member.contract().applicationMode(),
                member.contract() == null ? List.of() : member.contract().allowedAdjustments()));
        BigDecimal net = result.netUnitPrice();
        List<String> reasons = new ArrayList<>();
        reasons.add(contract == null ? "NO_CONTRACT" : "CONTRACT_SUPERSEDES_LIST");
        reasons.add("BOOK_SUPERSEDES_CATALOG");
        if (member.list().signum() == 0) reasons.add("EROSION_NOT_APPLICABLE");
        if (base.signum() == 0) reasons.add("DISCRETIONARY_NOT_APPLICABLE");
        if (ambiguous) reasons.add("AGREEMENT_REVIEW");
        else if (!member.eligible()) reasons.add("INCOMPATIBLE_UNIT");
        else if (terms != null && terms.mode() == Mode.FINAL) reasons.add("FINAL");
        else if (!recipient) reasons.add("QUALIFIER_ONLY");
        else if (tier == null) reasons.add("BELOW_TIER");
        else if (result.elements().stream().noneMatch(e -> e.stage() == TIER_VOLUME)) reasons.add("TIER_NOT_PERMITTED");
        if (policy.ceiling() != null && member.list().signum() > 0
                && member.list().subtract(net).compareTo(member.list().multiply(policy.ceiling())) > 0) {
            reasons.add("DISCOUNT_CEILING");
        }
        if (member.floor() != null && net.compareTo(member.floor()) < 0) {
            throw new BusinessException("Price below price book floor", "POOL_FLOOR_BREACH");
        }
        if (policy.minimumMargin() != null) {
            if (member.cost() == null) throw invalid("A verified cost is required for the absolute floor");
            if (belowMargin(net, member.cost(), policy.minimumMargin())) {
                throw new BusinessException("Price below absolute margin floor", "POOL_FLOOR_BREACH");
            }
        }
        if (member.cost() == null) {
            reasons.add("MARGIN_COST_MISSING");
        } else if (policy.guidanceMargin() != null && belowMargin(net, member.cost(), policy.guidanceMargin())) {
            reasons.add("MARGIN_GUIDANCE_BREACH");
        }
        BigDecimal delta = result.elements().stream().filter(e -> e.stage() == TIER_VOLUME)
                .map(e -> e.amount().multiply(BigDecimal.valueOf(member.quantity()))).findFirst().orElse(BigDecimal.ZERO);
        PoolEvidence evidence = new PoolEvidence(member.line().lineId(), policy.version(), policy.scope(),
                procedure.procedureKey(), procedure.versionNumber(), rulesVersion, bookVersion, hash,
                contract == null ? "PRICE_BOOK" : "CONTRACT", List.copyOf(reasons), policy.unit(), peak.members(),
                peak.quantity(), tier == null ? null : tier.tierId(), delta, reduction(member.list(), net),
                reduction(base, net), result.elements());
        return new PoolPlan.Price(sku, member.quantity(), member.list(), base, net, evidence);
    }

    // Cross-multiply: neither the displayed margin nor the currency-rounded amount decides a breach.
    private static boolean belowMargin(BigDecimal net, UnitCost cost, BigDecimal threshold) {
        return net.signum() <= 0 || net.multiply(BigDecimal.ONE.subtract(threshold)).compareTo(cost.unitCost()) < 0;
    }

    private static BigDecimal reduction(BigDecimal denominator, BigDecimal net) {
        return denominator.signum() <= 0 ? null : denominator.subtract(net).divide(denominator, 10, RoundingMode.HALF_UP);
    }

    /** Canonical across request order. Pin the server policy and resolved catalog facts without disclosing them. */
    private static String fingerprint(ObjectMapper mapper, PricingContext context, List<Member> members,
                                      PoolSchedule policy, ProcedureDefinition procedure, String book, String rules) {
        var lines = new TreeMap<String, Object>();
        for (Member m : members) {
            lines.put(m.line().lineId(), Arrays.asList(m.line(), m.product().getExternalId(), m.product().getCategory(),
                    m.product().getUnitOfMeasure(), m.quantity(), m.list(), m.contract(),
                    m.cost() == null ? null : List.of(m.cost().version(), m.cost().effectiveFrom())));
        }
        try {
            byte[] bytes = mapper.writeValueAsBytes(Arrays.asList(policy, procedure, book, rules, context.getQuoteExternalId(),
                    context.getPricingDate(), context.getTermStartDate(), context.getDurationInMonths(), lines));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException | JsonProcessingException ex) {
            throw invalid("Cannot pin commercial inputs");
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_QUANTITY_POOL");
    }
}
