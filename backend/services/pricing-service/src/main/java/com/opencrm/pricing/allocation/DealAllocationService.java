package com.opencrm.pricing.allocation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.allocation.DealAllocation.*;
import com.opencrm.pricing.allocation.DealAllocationProperties.Quote;
import com.opencrm.pricing.cost.CostBasisLookup;
import com.opencrm.pricing.cost.UnitCost;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.execution.MetricsCalculator;
import com.opencrm.pricing.execution.PricingExecutionService;
import com.opencrm.pricing.execution.margin.*;
import com.opencrm.pricing.pooling.PoolSchedule;
import com.opencrm.pricing.pooling.PoolingProperties;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingLineRequest;
import com.opencrm.pricing.waterfall.PricingResult;
import com.opencrm.rules.drools.DroolsRulesEngine;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static com.opencrm.pricing.allocation.CommercialSplit.invalid;

@Service
@RequiredArgsConstructor
class DealAllocationService {
    private final DealAllocationProperties config;
    private final PoolingProperties pooling;
    private final PricingExecutionService execution;
    private final CostBasisLookup costs;
    private final CurrencyRounding rounding;
    private final MarginProperties margin;
    private final DroolsRulesEngine engine;
    private final DealAllocationLedger ledger;
    private final ObjectMapper json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public DealAllocation preview(Request request) {
        return evaluate(principal().getTenantId(), request);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public DealAllocation accept(Acceptance acceptance) {
        UserContext principal = principal();
        DealAllocation current = evaluate(principal.getTenantId(), acceptance.request());
        if (!current.digest().equals(acceptance.digest())) {
            throw new BusinessException("Reevaluate the changed quote", HttpStatus.CONFLICT, "ALLOCATION_CHANGED");
        }
        // An approval route is not proof of approval. There is no client-supplied override.
        if (current.status() != Status.PROPOSED) {
            throw new BusinessException("Allocation blocked or requires approval", HttpStatus.CONFLICT, "ALLOCATION_BLOCKED");
        }
        ledger.insert(principal.getTenantId(), principal.getUserId(), current);
        return current.accepted();
    }

    @Transactional
    public Reversal reverse(String digest) {
        UserContext principal = principal();
        DealAllocation recorded = ledger.consume(principal.getTenantId(), principal.getUserId(), digest)
                .orElseThrow(() -> new BusinessException("No active allocation", HttpStatus.NOT_FOUND, "ALLOCATION_NOT_FOUND"));
        return new Reversal(recorded.quoteId(), recorded.version(), recorded.currency(), recorded.digest(),
                recorded.shares().stream().map(s -> new Credit(s.lineId(), s.period(), s.discount().negate())).toList());
    }

    private DealAllocation evaluate(String tenant, Request request) {
        var matches = config.getQuotes().stream()
                .filter(q -> q.tenantId().equals(tenant) && q.quoteId().equals(request.quoteId())).toList();
        if (matches.size() != 1 || !matches.getFirst().version().equals(request.version())) {
            throw invalid("A unique current quote version is required");
        }
        Quote quote = matches.getFirst();
        PoolSchedule policy = schedule(quote);
        var context = PricingContext.builder().quoteExternalId(quote.quoteId()).customerExternalId(quote.account())
                .region(quote.region()).currency(quote.currency()).pricingDate(quote.pricingDate())
                .termStartDate(quote.termStartDate()).durationInMonths(quote.durationInMonths())
                .lineItems(quote.items().stream().map(item -> PricingLineRequest.builder()
                        .productExternalId(item.sku()).quantity(item.quantity()).pool(item.pool()).build()).toList())
                .build();
        Map<String, BigDecimal> floors = new HashMap<>();
        Map<String, String> units = new HashMap<>();
        Map<String, String> types = new HashMap<>();
        // Capture the very same price book and products used by the released procedure. No live pricing audit.
        PricingResult result = execution.simulate(context, (book, catalog) -> {
            if (book.getEntries() == null) throw invalid("Missing price book");
            book.getEntries().forEach((sku, entry) -> floors.put(sku, entry.getFloorPrice()));
            catalog.forEach((sku, product) -> {
                units.put(sku, product.getUnitOfMeasure());
                if (product.getProductType() != null) types.put(sku, product.getProductType().name());
            });
        });
        if (!result.isSuccess() || result.getLineResults().size() != quote.items().size()) {
            throw invalid("Cannot reconcile priced periods");
        }
        List<AllocationBasis> basis = new ArrayList<>();
        for (int i = 0; i < quote.items().size(); i++) {
            var item = quote.items().get(i);
            var line = result.getLineResults().get(i);
            UnitCost cost = costs.find(item.sku(), item.pool().start(), quote.pricingDate())
                    .filter(c -> item.sku().equals(c.productExternalId()) && quote.currency().equals(c.currency())
                            && c.billingUnit() != null && c.billingUnit().equals(units.get(item.sku()))
                            && c.effectiveFrom() != null && !c.effectiveFrom().isAfter(item.pool().start())
                            && c.unitCost() != null && c.unitCost().signum() > 0)
                    .orElseThrow(() -> invalid("Verified period cost required"));
            basis.add(AllocationBasis.from(item, line, policy, rounding.round(line.getFinalPrice(), quote.currency()),
                    floors.get(item.sku()), cost.unitCost()));
        }
        var split = CommercialSplit.calculate(request, basis.stream().map(b -> b.weight(policy)).toList(),
                rounding.fractionDigits(quote.currency()));
        Set<String> routes = new TreeSet<>();
        collectRoutes(result, routes);
        if (split.shortfall().signum() > 0) routes.add("DEAL_DESK");
        List<Share> shares = new ArrayList<>();
        for (int i = 0; i < basis.size(); i++) {
            shares.add(basis.get(i).share(split.discounts().get(i), policy, routes));
        }
        if (margin.getSource() == MarginSource.COST_BASIS) {
            recheckMargin(result, quote.currency(), types, basis, shares, routes);
        }
        var status = split.shortfall().signum() > 0 ? Status.BLOCKED
                : routes.isEmpty() ? Status.PROPOSED : Status.REQUIRES_APPROVAL;
        // The split already pins the exact requested amount in currency scale.
        String digest = digest(List.of("commercial-v1", quote, request.targetNet() != null,
                basis, split, shares, routes, margin.getSource()));
        return new DealAllocation(quote.quoteId(), quote.version(), quote.currency(), digest, status,
                split.requested(), split.available(), split.shortfall(), List.copyOf(routes), List.copyOf(shares));
    }

    private PoolSchedule schedule(Quote quote) {
        var first = quote.items().getFirst().pool();
        var matches = pooling.getSchedules().stream().filter(s -> s.tenantId().equals(quote.tenantId())
                && s.account().equals(quote.account()) && s.region().equals(quote.region())
                && s.channel().equals(first.channel()) && s.currency().equals(quote.currency())).toList();
        if (!pooling.isEnabled() || matches.size() != 1 || !matches.getFirst().version().equals(first.version())) {
            throw invalid("Released pricing inputs required");
        }
        return matches.getFirst();
    }

    private void recheckMargin(PricingResult result, String currency, Map<String, String> types,
                               List<AllocationBasis> basis, List<Share> shares, Set<String> routes) {
        var lines = new ArrayList<LineMargin>();
        for (int i = 0; i < basis.size(); i++) {
            var b = basis.get(i);
            var net = b.extended().subtract(shares.get(i).discount()).min(shares.get(i).net());
            lines.add(LineMargin.builder().lineIndex(i).productExternalId(b.item().sku()).net(net).cost(b.cost())
                    .marginFraction(MetricsCalculator.marginFraction(net, b.cost())).build());
        }
        new MarginGovernance().evaluate(result, MarginAssessment.builder().lines(lines).build(), engine, currency, types);
        for (int i = 0; i < shares.size(); i++) {
            Object governance = result.getLineResults().get(i).getMetadata().get("marginGovernance");
            if (governance instanceof Map<?, ?> facts && facts.get("reasons") instanceof List<?> reasons
                    && reasons.contains(MarginGovernance.BELOW_FLOOR)) {
                var s = shares.get(i);
                var codes = new ArrayList<>(s.reasons());
                codes.add(MarginGovernance.BELOW_FLOOR);
                shares.set(i, new Share(s.lineId(), s.period(), s.discount(), s.net(), s.erosion(),
                        s.discretionary(), List.copyOf(codes), s.before()));
                routes.add("DEAL_DESK");
            }
        }
        collectRoutes(result, routes);
    }

    private static void collectRoutes(PricingResult result, Set<String> routes) {
        if ("PENDING".equals(result.getApprovalState()) && result.getApprovalTier() != null) {
            routes.add(result.getApprovalTier());
        } else if (!"APPROVED".equals(result.getApprovalState())) {
            throw invalid("Unresolved pricing approval");
        }
    }

    private String digest(Object inputs) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(inputs)));
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw invalid("Cannot pin allocation inputs");
        }
    }

    private UserContext principal() {
        if (!config.isEnabled()) {
            throw new BusinessException("Deal allocation disabled", HttpStatus.NOT_FOUND, "ALLOCATION_DISABLED");
        }
        return SecurityUtils.getCurrentUser()
                .filter(user -> user.hasRole(DealAllocationSecurityConfiguration.DESK))
                .filter(user -> user.getTenantId() != null && !user.getTenantId().isBlank())
                .filter(user -> user.getUserId() != null && !user.getUserId().isBlank()
                        && !"SYSTEM".equalsIgnoreCase(user.getUserId().trim()))
                .orElseThrow(() -> new BusinessException("Verified Deal Desk actor required",
                        HttpStatus.FORBIDDEN, "ALLOCATION_FORBIDDEN"));
    }
}
