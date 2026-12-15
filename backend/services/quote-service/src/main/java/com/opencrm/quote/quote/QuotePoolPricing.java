package com.opencrm.quote.quote;

import com.opencrm.common.dto.ApiResponse;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.common.exception.ResourceNotFoundException;
import com.opencrm.common.dto.PooledQuote;
import com.opencrm.quote.client.PoolPricingClient;
import com.opencrm.quote.client.PricingExecuteView;
import com.opencrm.quote.client.PricingLineResultView;
import com.opencrm.quote.client.RoutingMatrixSubmitRequest.PoolFacts;
import com.opencrm.quote.lineitem.QuoteLineItem;
import com.opencrm.quote.ramp.RampScheduleViews;
import com.opencrm.security.SecurityUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

import static com.opencrm.common.dto.PooledQuote.miss;

@Component
public class QuotePoolPricing {
    private final QuoteRepository quotes;
    private final PoolBundleCatalog catalog;
    private final PoolPricingClient client;
    private final RestClient routing;
    private static final List<String> TIERS = List.of("DEAL_DESK", "SALES_VP", "CFO");

    @Autowired
    public QuotePoolPricing(QuoteRepository quotes, PoolBundleCatalog catalog, PoolPricingClient client,
                            @Qualifier("approvalRoutingSubmitRestClient") RestClient routing) {
        this.quotes = quotes;
        this.catalog = catalog;
        this.client = client;
        this.routing = routing;
    }

    public QuotePoolPricing(QuoteRepository quotes, PoolBundleCatalog catalog, PoolPricingClient client) {
        this(quotes, catalog, client, null);
    }

    private record Decision(String verdict, List<String> requiredTiers) {}
    public record Review(PoolFacts facts, List<String> requiredTiers) {
        String highestTier() {
            return requiredTiers.isEmpty() ? null : requiredTiers.getLast();
        }
    }

    PricingExecuteView calculate(Quote candidate, List<QuoteLineItem> items) {
        var result = price(candidate, items);
        Review review = evaluate(result);
        result.setApprovalTier(review.highestTier());
        if (!review.requiredTiers().isEmpty()) result.setApprovalState("PENDING");
        candidate.setPoolInputHash(hash(result.getLineResults().getFirst()));
        return result;
    }

    // Never use stored economics to price. Compare at the quote columns' persisted precision before
    // forwarding an approval: a mismatch requires an explicit calculate, not a silent new approval.
    public Review verifySubmission(Quote quote) {
        var items = quote.getLineItems();
        var result = price(quote, items);
        if (!hash(result.getLineResults().getFirst()).equals(quote.getPoolInputHash())) throw mismatch();
        Review review = evaluate(result);
        if (!Objects.equals(quote.getApprovalTier(), review.highestTier())) throw mismatch();
        BigDecimal subtotal = BigDecimal.ZERO, discount = BigDecimal.ZERO, total = BigDecimal.ZERO;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            var row = result.getLineResults().get(i);
            check(item.getListPrice(), row.getListPrice(), 2);
            check(item.getUnitPrice(), row.getUnitPrice(), 2);
            check(item.getNetPrice(), row.getUnitPrice(), 2);
            check(item.getDiscountRate(), row.getDiscountRate(), 4);
            check(item.getDiscountAmount(), row.getDiscountAmount(), 2);
            check(item.getExtendedAmount(), row.getFinalPrice(), 2);
            subtotal = subtotal.add(row.getListPrice().multiply(BigDecimal.valueOf(item.getQuantity())));
            discount = discount.add(row.getDiscountAmount());
            total = total.add(row.getFinalPrice());
        }
        check(quote.getSubtotal(), subtotal, 2);
        check(quote.getTotalDiscount(), discount, 2);
        check(quote.getTotalAmount(), total, 2);
        return review;
    }

    /** Ask BC-04 on both calculate and replay. Keep unrelated quote-level explanations out of this mapping. */
    private Review evaluate(PricingExecuteView result) {
        var reasons = new LinkedHashSet<String>();
        for (var row : result.getLineResults()) {
            var codes = row.getPool().path("reasons");
            if (!codes.isArray() || codes.isEmpty()) throw mismatch();
            for (var code : codes) {
                if (!code.isTextual() || code.textValue().isBlank()) throw mismatch();
                reasons.add(code.textValue());
            }
        }
        var facts = new PoolFacts(result.getApprovalState(), result.getApprovalTier(), List.copyOf(reasons));
        if (routing == null) throw unavailable();
        ApiResponse<Decision> response;
        try {
            response = routing.post().uri("/api/v1/approvals/internal/pool-evaluation").body(facts)
                    .retrieve().body(new ParameterizedTypeReference<>() {});
        } catch (RestClientException ex) {
            throw unavailable();
        }
        if (response == null || !response.isSuccess() || response.getData() == null) throw unavailable();
        Decision decision = response.getData();
        if ("BLOCKED".equals(decision.verdict())) {
            throw new BusinessException("Pool approval facts blocked submission", HttpStatus.CONFLICT, "POLICY_BLOCKED");
        }
        List<String> tiers = decision.requiredTiers();
        // Reject unknown, duplicate, out-of-order and inconsistent responses instead of lowering authority.
        if (tiers == null || !TIERS.stream().filter(tiers::contains).toList().equals(tiers)
                || !(tiers.isEmpty() ? "PASS" : "REQUIRES_APPROVAL").equals(decision.verdict())
                || ("PENDING".equals(facts.pricingState()) && tiers.isEmpty())
                || (facts.pricingTier() != null && TIERS.contains(facts.pricingTier())
                    && !tiers.contains(facts.pricingTier()))) throw unavailable();
        return new Review(facts, List.copyOf(tiers));
    }

    private static BusinessException unavailable() {
        return new BusinessException("Pool approval evaluation unavailable",
                HttpStatus.SERVICE_UNAVAILABLE, "POOL_APPROVAL_UNAVAILABLE");
    }

    private PricingExecuteView price(Quote candidate, List<QuoteLineItem> items) {
        try {
            return priceSnapshot(candidate, items);
        } catch (ResourceNotFoundException ignored) {
            // Match the outer QuoteVisibility check, including the caller's lookup key.
            throw new ResourceNotFoundException("Quote", candidate.getId());
        }
    }

    private PricingExecuteView priceSnapshot(Quote candidate, List<QuoteLineItem> items) {
        var user = SecurityUtils.getCurrentUser().orElseThrow(PooledQuote::miss);
        String tenant = QuoteTenantResolver.currentTenantId();
        if (tenant == null) throw miss();
        Quote stored = quotes.findByQuoteNumberAndTenantIdAndDeletedFalse(candidate.getQuoteNumber(), tenant)
                .orElseThrow(PooledQuote::miss);
        if (!tenant.equals(stored.getTenantId()) || !tenant.equals(candidate.getTenantId())
                || stored.getId() == null || !stored.getId().equals(candidate.getId())
                || (user.getAccountId() != null && !user.getAccountId().isBlank()
                    && !user.getAccountId().strip().equals(stored.getCustomerExternalId()))
                || stored.getPoolVersion() == null || stored.getStartDate() == null || stored.getDurationInMonths() <= 0
                || stored.getTargetSubscriptionNumber() != null || !header(stored, List.of()).equals(header(candidate, List.of()))) {
            throw miss();
        }
        List<PooledQuote.Line> lines = members(stored, items);
        var result = client.price(header(stored, lines));
        var rows = result.getLineResults();
        if (rows == null || rows.size() != lines.size()) throw mismatch();
        String inputHash = hash(rows.getFirst());
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var line = lines.get(i);
            if (!inputHash.equals(hash(row)) || !line.lineId().equals(row.getPool().path("lineId").asText())
                    || !line.productExternalId().equals(row.getProductExternalId())
                    || !Objects.equals(line.lineItemType(), row.getLineItemType())
                    || !Objects.equals(line.quantity(), row.getQuantity()) || row.getListPrice() == null
                    || row.getUnitPrice() == null || row.getFinalPrice() == null || row.getDiscountAmount() == null
                    || row.getDiscountRate() == null || row.getPricedPeriods() != null) throw mismatch();
        }
        return result;
    }

    private PooledQuote header(Quote q, List<PooledQuote.Line> lines) {
        return new PooledQuote(q.getTenantId(), q.getQuoteNumber(), q.getCustomerExternalId(), q.getRegion(),
                q.getCurrency(), q.getStartDate(), q.getDurationInMonths(), q.getPoolVersion(), q.getSubscriptionType(),
                q.getDealType() == null ? null : q.getDealType().name(), lines);
    }

    /** The calculate query determines display order only. Consume each member of the persisted association once. */
    private List<PooledQuote.Line> members(Quote quote, List<QuoteLineItem> items) {
        if (items.isEmpty() || items.size() > PooledQuote.MAX_LINES || items.size() != quote.getLineItems().size()) throw miss();
        LocalDate end = quote.getStartDate().plusMonths(quote.getDurationInMonths());
        var remaining = new HashMap<Long, PooledQuote.Line>();
        for (var item : quote.getLineItems()) {
            var line = line(quote, item);
            if (remaining.put(item.getId(), line) != null || line.quantity() <= 0 || line.quantity() > PooledQuote.MAX_QUANTITY
                    || line.billingUnit() == null || line.billingUnit().isBlank() || line.productExternalId() == null
                    || line.start() == null || line.endExclusive() == null || !line.start().isBefore(line.endExclusive())
                    || line.start().isBefore(quote.getStartDate()) || line.endExclusive().isAfter(end)
                    || (quote.getEndDate() != null && line.endExclusive().minusDays(1).isAfter(quote.getEndDate()))
                    || (line.bundleId() != null && !catalog.contains(quote.getTenantId(), line.bundleId(), line.productExternalId()))) {
                throw miss();
            }
        }
        var ordered = new ArrayList<PooledQuote.Line>();
        for (var item : items) {
            var stored = remaining.remove(item.getId());
            if (stored == null || !stored.equals(line(quote, item))) throw miss();
            ordered.add(stored);
        }
        return List.copyOf(ordered);
    }

    private PooledQuote.Line line(Quote quote, QuoteLineItem item) {
        if (item.getId() == null || item.isDeleted() || item.getQuote() == null
                || !quote.getId().equals(item.getQuote().getId()) || RampScheduleViews.hasSteps(item)
                || item.getHybridMigrationJson() != null || item.getInitialProrationJson() != null) throw miss();
        return new PooledQuote.Line(item.getId().toString(), item.getProductExternalId(), item.getQuantity(),
                item.getUnitOfMeasure(), item.getLineItemType(), item.getPoolBundleId(), item.getGroupName(),
                item.getServiceStart(), item.getServiceEndExclusive());
    }

    private static String hash(PricingLineResultView row) {
        if (row == null || row.getPool() == null) throw mismatch();
        String hash = row.getPool().path("inputHash").asText();
        if (!hash.matches("[0-9a-f]{64}")) throw mismatch();
        return hash;
    }

    private static void check(BigDecimal stored, BigDecimal actual, int scale) {
        if (stored == null || stored.compareTo(actual.setScale(scale, RoundingMode.HALF_UP)) != 0) throw mismatch();
    }

    private static BusinessException mismatch() {
        return new BusinessException("Recorded pool inputs have changed", HttpStatus.CONFLICT, "POOL_REPLAY_MISMATCH");
    }
}
