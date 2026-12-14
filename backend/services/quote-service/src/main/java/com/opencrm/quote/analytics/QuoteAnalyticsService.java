package com.opencrm.quote.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.common.exception.BusinessException;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.CurrencyErosionReport;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.CycleTimeGroup;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.CycleTimeSummary;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.ErosionGroup;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuarterlyErosionPoint;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteCycleStatsResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsDtos.QuoteErosionReportResponse;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.LineFact;
import com.opencrm.quote.analytics.QuoteAnalyticsFactReader.QuoteFact;
import com.opencrm.quote.quote.ApprovalState;
import com.opencrm.quote.quote.DealType;
import com.opencrm.quote.quote.QuoteStatus;
import com.opencrm.quote.quote.QuoteTenantResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only analytics engine for DRG-501 (quote cycle-time statistics) and DRG-502 (discount &amp; margin erosion).
 * Strictly scoped to the verified caller tenant (403 {@code TENANT_REQUIRED} when absent) and strictly grouped by
 * currency on monetary erosion reports so mixed currencies are never summed 1:1.
 */
@Service
@RequiredArgsConstructor
public class QuoteAnalyticsService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100.00");
    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600L);
    private static final String UNASSIGNED = "UNASSIGNED";
    private static final String UNCLASSIFIED = "UNCLASSIFIED";
    private static final String UNKNOWN_CURRENCY = "UNKNOWN";
    private static final String UNKNOWN_QUARTER = "UNKNOWN";

    private static final Set<QuoteStatus> TERMINAL_DECISION_STATUSES = EnumSet.of(
            QuoteStatus.ACCEPTED,
            QuoteStatus.APPROVED,
            QuoteStatus.REJECTED,
            QuoteStatus.EXPIRED,
            QuoteStatus.CANCELLED
    );

    private final QuoteAnalyticsFactReader factReader;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public QuoteCycleStatsResponse getCycleStats(
            String fromRaw,
            String toRaw,
            String region,
            String dealTypeRaw,
            String ownerId,
            String productId) {
        String tenantId = requireTenant();
        Instant from = parseInstantBound(fromRaw, false, "from");
        Instant to = parseInstantBound(toRaw, true, "to");
        validateDateRange(from, to);
        DealType dealType = parseDealType(dealTypeRaw);
        String normalizedRegion = normalizeOptional(region);
        String normalizedOwner = normalizeOptional(ownerId);
        String normalizedProduct = normalizeOptional(productId);

        List<QuoteFact> filtered = factReader.findQuoteFacts(tenantId).stream()
                .filter(q -> matchesDateRange(q.createdAt(), from, to))
                .filter(q -> matchesIgnoreCase(q.region(), normalizedRegion))
                .filter(q -> dealType == null || q.dealType() == dealType)
                .filter(q -> matchesExact(q.ownerId(), normalizedOwner))
                .filter(q -> matchesProduct(q, normalizedProduct))
                .toList();

        Map<String, Long> countsByStatus = new TreeMap<>();
        Map<String, Long> countsByApprovalState = new TreeMap<>();
        Map<String, Long> countsByApprovalTier = new TreeMap<>();
        List<BigDecimal> allCycleHours = new ArrayList<>();

        Map<String, List<QuoteFact>> bySegment = new TreeMap<>();
        Map<String, List<QuoteFact>> byRegion = new TreeMap<>();
        Map<String, List<QuoteFact>> byStatus = new TreeMap<>();

        for (QuoteFact quote : filtered) {
            String statusKey = quote.status() != null ? quote.status().name() : UNASSIGNED;
            String approvalStateKey = quote.approvalState() != null
                    ? quote.approvalState().name()
                    : ApprovalState.NONE.name();
            String segmentKey = quote.dealType() != null ? quote.dealType().name() : UNASSIGNED;
            String regionKey = normalizeLabel(quote.region(), UNASSIGNED);

            countsByStatus.merge(statusKey, 1L, (left, right) -> Long.sum(left, right));
            countsByApprovalState.merge(approvalStateKey, 1L, (left, right) -> Long.sum(left, right));
            if (quote.approvalTier() != null && !quote.approvalTier().isBlank()) {
                countsByApprovalTier.merge(quote.approvalTier().trim().toUpperCase(Locale.ROOT), 1L, (left, right) -> Long.sum(left, right));
            }

            BigDecimal cycleHours = cycleHoursOf(quote);
            if (cycleHours != null) {
                allCycleHours.add(cycleHours);
            }

            bySegment.computeIfAbsent(segmentKey, _ -> new ArrayList<>()).add(quote);
            byRegion.computeIfAbsent(regionKey, _ -> new ArrayList<>()).add(quote);
            byStatus.computeIfAbsent(statusKey, _ -> new ArrayList<>()).add(quote);
        }

        CycleTimeSummary overall = summarizeCycleHours(allCycleHours);
        return new QuoteCycleStatsResponse(
                filtered.size(),
                allCycleHours.size(),
                Collections.unmodifiableMap(new LinkedHashMap<>(countsByStatus)),
                Collections.unmodifiableMap(new LinkedHashMap<>(countsByApprovalState)),
                Collections.unmodifiableMap(new LinkedHashMap<>(countsByApprovalTier)),
                overall,
                toCycleGroups(bySegment),
                toCycleGroups(byRegion),
                toCycleGroups(byStatus)
        );
    }

    @Transactional(readOnly = true)
    public QuoteErosionReportResponse getErosionReport(
            String fromRaw,
            String toRaw,
            String region,
            String dealTypeRaw,
            String currency) {
        String tenantId = requireTenant();
        Instant from = parseInstantBound(fromRaw, false, "from");
        Instant to = parseInstantBound(toRaw, true, "to");
        validateDateRange(from, to);
        DealType dealType = parseDealType(dealTypeRaw);
        String normalizedRegion = normalizeOptional(region);
        String normalizedCurrency = normalizeCurrencyFilter(currency);

        List<QuoteFact> filtered = factReader.findQuoteFacts(tenantId).stream()
                .filter(q -> matchesDateRange(q.createdAt(), from, to))
                .filter(q -> matchesIgnoreCase(q.region(), normalizedRegion))
                .filter(q -> dealType == null || q.dealType() == dealType)
                .filter(q -> normalizedCurrency == null
                        || normalizedCurrency.equals(normalizeCurrencyKey(q.currency())))
                .toList();

        // CRITICAL INVARIANT: Partition strictly by currency first — never sum mixed currencies 1:1.
        Map<String, List<QuoteFact>> quotesByCurrency = new TreeMap<>();
        for (QuoteFact quote : filtered) {
            String currencyKey = normalizeCurrencyKey(quote.currency());
            quotesByCurrency.computeIfAbsent(currencyKey, _ -> new ArrayList<>()).add(quote);
        }

        List<CurrencyErosionReport> currencyReports = new ArrayList<>(quotesByCurrency.size());
        for (Map.Entry<String, List<QuoteFact>> entry : quotesByCurrency.entrySet()) {
            currencyReports.add(buildCurrencyErosionReport(entry.getKey(), entry.getValue()));
        }

        return new QuoteErosionReportResponse(
                filtered.size(),
                true,
                List.copyOf(currencyReports)
        );
    }

    private CurrencyErosionReport buildCurrencyErosionReport(String currency, List<QuoteFact> quotes) {
        ErosionAccumulator overall = new ErosionAccumulator();
        Map<String, ErosionAccumulator> bySegment = new TreeMap<>();
        Map<String, ErosionAccumulator> byRegion = new TreeMap<>();
        Map<String, ErosionAccumulator> byProductFamily = new TreeMap<>();
        Map<String, ErosionAccumulator> byQuarter = new TreeMap<>();

        for (QuoteFact quote : quotes) {
            String segmentKey = quote.dealType() != null ? quote.dealType().name() : UNASSIGNED;
            String regionKey = normalizeLabel(quote.region(), UNASSIGNED);
            String quarterKey = quarterOf(quote.createdAt());
            BigDecimal quoteGuidancePct = extractGuidanceDiscountPercent(quote.pricingWaterfallJson());

            List<LineFact> lines = quote.lines();
            if (lines == null || lines.isEmpty()) {
                BigDecimal gross = nonNegative(quote.subtotal());
                BigDecimal discount = nonNegative(quote.totalDiscount());
                if (gross.compareTo(BigDecimal.ZERO) == 0 && quote.totalAmount() != null) {
                    gross = nonNegative(quote.totalAmount()).add(discount);
                }
                BigDecimal net = gross.subtract(discount).max(BigDecimal.ZERO);
                BigDecimal guidancePct = quoteGuidancePct != null ? quoteGuidancePct : BigDecimal.ZERO;
                ErosionObservation obs = new ErosionObservation(
                        quote.id(), gross, discount, net, guidancePct, null, false);

                overall.record(obs);
                bySegment.computeIfAbsent(segmentKey, _ -> new ErosionAccumulator()).record(obs);
                byRegion.computeIfAbsent(regionKey, _ -> new ErosionAccumulator()).record(obs);
                byProductFamily.computeIfAbsent(UNCLASSIFIED, _ -> new ErosionAccumulator()).record(obs);
                byQuarter.computeIfAbsent(quarterKey, _ -> new ErosionAccumulator()).record(obs);
            } else {
                for (LineFact line : lines) {
                    ErosionObservation obs = toLineObservation(quote.id(), line, quoteGuidancePct);
                    String familyKey = productFamilyOf(line);

                    overall.record(obs);
                    bySegment.computeIfAbsent(segmentKey, _ -> new ErosionAccumulator()).record(obs);
                    byRegion.computeIfAbsent(regionKey, _ -> new ErosionAccumulator()).record(obs);
                    byProductFamily.computeIfAbsent(familyKey, _ -> new ErosionAccumulator()).record(obs);
                    byQuarter.computeIfAbsent(quarterKey, _ -> new ErosionAccumulator()).record(obs);
                }
            }
        }

        ErosionGroup summary = overall.toGroup(currency);
        return new CurrencyErosionReport(
                currency,
                summary.quoteCount(),
                summary.lineCount(),
                summary.grossAmount(),
                summary.totalDiscountAmount(),
                summary.netAmount(),
                summary.realizedDiscountRate(),
                summary.guidanceDiscountRate(),
                summary.erosionScore(),
                summary.averageMarginPercent(),
                toErosionGroups(bySegment),
                toErosionGroups(byRegion),
                toErosionGroups(byProductFamily),
                toQuarterlyPoints(byQuarter)
        );
    }

    private ErosionObservation toLineObservation(Long quoteId, LineFact line, BigDecimal quoteGuidancePct) {
        int qty = Math.max(line.quantity(), 0);
        BigDecimal baseUnit = line.listPrice() != null ? line.listPrice() : line.unitPrice();
        BigDecimal gross = baseUnit != null
                ? nonNegative(baseUnit).multiply(BigDecimal.valueOf(qty))
                : BigDecimal.ZERO;

        BigDecimal net;
        if (line.extendedAmount() != null) {
            net = nonNegative(line.extendedAmount());
        } else if (line.netPrice() != null) {
            net = nonNegative(line.netPrice()).multiply(BigDecimal.valueOf(qty));
        } else {
            BigDecimal rawDiscount = resolveLineDiscount(gross, line);
            net = gross.subtract(rawDiscount).max(BigDecimal.ZERO);
        }

        BigDecimal discount = resolveLineDiscount(gross, line);
        if (discount.compareTo(BigDecimal.ZERO) == 0 && gross.compareTo(net) > 0) {
            discount = gross.subtract(net);
        }
        if (gross.compareTo(BigDecimal.ZERO) == 0 && net.compareTo(BigDecimal.ZERO) > 0) {
            gross = net.add(discount);
        }

        BigDecimal lineGuidancePct = extractGuidanceDiscountPercent(line.pricingWaterfallJson());
        BigDecimal effectiveGuidancePct = lineGuidancePct != null
                ? lineGuidancePct
                : (quoteGuidancePct != null ? quoteGuidancePct : BigDecimal.ZERO);

        BigDecimal marginPct = line.marginFraction() != null
                ? line.marginFraction().multiply(BigDecimal.valueOf(100))
                : null;

        return new ErosionObservation(quoteId, gross, discount, net, effectiveGuidancePct, marginPct, true);
    }

    private static BigDecimal resolveLineDiscount(BigDecimal gross, LineFact line) {
        if (line.discountAmount() != null && line.discountAmount().compareTo(BigDecimal.ZERO) > 0) {
            return line.discountAmount();
        }
        if (line.discountRate() != null && line.discountRate().compareTo(BigDecimal.ZERO) > 0
                && gross.compareTo(BigDecimal.ZERO) > 0) {
            return gross.multiply(line.discountRate())
                    .divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO;
    }

    /**
     * Extracts guidance/target discount percentage from pricing waterfall JSON when present.
     * Falls back to {@code null} (list-price 0.00% baseline) when absent or unparseable.
     */
    BigDecimal extractGuidanceDiscountPercent(String pricingWaterfallJson) {
        if (pricingWaterfallJson == null || pricingWaterfallJson.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(pricingWaterfallJson);
            if (root == null || root.isNull()) {
                return null;
            }
            BigDecimal direct = findGuidancePercent(root);
            if (direct != null) {
                return clampPercent(direct);
            }
            for (String nestedKey : new String[]{"guidance", "waterfall", "summary"}) {
                JsonNode nested = root.get(nestedKey);
                if (nested != null && nested.isObject()) {
                    BigDecimal found = findGuidancePercent(nested);
                    if (found != null) {
                        return clampPercent(found);
                    }
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private static BigDecimal findGuidancePercent(JsonNode node) {
        for (String field : new String[]{
                "guidanceDiscountPercent",
                "guidanceDiscountRate",
                "targetDiscountPercent",
                "targetDiscountRate",
                "baselineDiscountPercent"
        }) {
            JsonNode value = node.get(field);
            if (value != null && value.isNumber()) {
                return value.decimalValue();
            }
            if (value != null && value.isTextual()) {
                try {
                    return new BigDecimal(value.asText().trim());
                } catch (NumberFormatException ignored) {
                    // continue searching
                }
            }
        }
        return null;
    }

    private static List<CycleTimeGroup> toCycleGroups(Map<String, List<QuoteFact>> grouped) {
        List<CycleTimeGroup> result = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<QuoteFact>> entry : grouped.entrySet()) {
            List<BigDecimal> durations = new ArrayList<>();
            for (QuoteFact quote : entry.getValue()) {
                BigDecimal hours = cycleHoursOf(quote);
                if (hours != null) {
                    durations.add(hours);
                }
            }
            CycleTimeSummary summary = summarizeCycleHours(durations);
            result.add(new CycleTimeGroup(
                    entry.getKey(),
                    entry.getValue().size(),
                    summary.sampleCount(),
                    summary.avgHours(),
                    summary.p50Hours(),
                    summary.p95Hours()
            ));
        }
        return List.copyOf(result);
    }

    private static BigDecimal cycleHoursOf(QuoteFact quote) {
        if (quote.createdAt() == null || quote.status() == null
                || !TERMINAL_DECISION_STATUSES.contains(quote.status())) {
            return null;
        }
        Instant end;
        if (quote.status() == QuoteStatus.ACCEPTED) {
            end = quote.acceptedAt() != null ? quote.acceptedAt() : quote.updatedAt();
        } else {
            end = quote.updatedAt();
        }
        if (end == null) {
            return null;
        }
        long seconds = Math.max(0L, Duration.between(quote.createdAt(), end).getSeconds());
        return BigDecimal.valueOf(seconds).divide(SECONDS_PER_HOUR, 6, RoundingMode.HALF_UP);
    }

    private static CycleTimeSummary summarizeCycleHours(List<BigDecimal> rawHours) {
        if (rawHours.isEmpty()) {
            return new CycleTimeSummary(0L, null, null, null);
        }
        List<BigDecimal> sorted = new ArrayList<>(rawHours);
        sorted.sort(Comparator.naturalOrder());

        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal h : sorted) {
            sum = sum.add(h);
        }
        BigDecimal avg = sum.divide(BigDecimal.valueOf(sorted.size()), 2, RoundingMode.HALF_UP);
        BigDecimal p50 = percentileNearestRank(sorted, 50).setScale(2, RoundingMode.HALF_UP);
        BigDecimal p95 = percentileNearestRank(sorted, 95).setScale(2, RoundingMode.HALF_UP);
        return new CycleTimeSummary(sorted.size(), avg, p50, p95);
    }

    private static BigDecimal percentileNearestRank(List<BigDecimal> sorted, int percentile) {
        int index = Math.max(0, (int) Math.ceil((percentile / 100.0) * sorted.size()) - 1);
        return sorted.get(Math.min(index, sorted.size() - 1));
    }

    private static List<ErosionGroup> toErosionGroups(Map<String, ErosionAccumulator> grouped) {
        List<ErosionGroup> result = new ArrayList<>(grouped.size());
        for (Map.Entry<String, ErosionAccumulator> entry : grouped.entrySet()) {
            result.add(entry.getValue().toGroup(entry.getKey()));
        }
        return List.copyOf(result);
    }

    private static List<QuarterlyErosionPoint> toQuarterlyPoints(Map<String, ErosionAccumulator> byQuarter) {
        List<QuarterlyErosionPoint> result = new ArrayList<>(byQuarter.size());
        for (Map.Entry<String, ErosionAccumulator> entry : byQuarter.entrySet()) {
            ErosionGroup g = entry.getValue().toGroup(entry.getKey());
            result.add(new QuarterlyErosionPoint(
                    g.key(),
                    g.quoteCount(),
                    g.lineCount(),
                    g.grossAmount(),
                    g.totalDiscountAmount(),
                    g.netAmount(),
                    g.realizedDiscountRate(),
                    g.guidanceDiscountRate(),
                    g.erosionScore(),
                    g.averageMarginPercent()
            ));
        }
        return List.copyOf(result);
    }

    private static String quarterOf(Instant createdAt) {
        if (createdAt == null) {
            return UNKNOWN_QUARTER;
        }
        ZonedDateTime utc = createdAt.atZone(ZoneOffset.UTC);
        int quarter = ((utc.getMonthValue() - 1) / 3) + 1;
        return utc.getYear() + "-Q" + quarter;
    }

    private static String productFamilyOf(LineFact line) {
        if (line.productType() != null && !line.productType().isBlank()) {
            return line.productType().trim().toUpperCase(Locale.ROOT);
        }
        if (line.groupName() != null && !line.groupName().isBlank()) {
            return line.groupName().trim();
        }
        if (line.lineItemType() != null && !line.lineItemType().isBlank()) {
            return line.lineItemType().trim().toUpperCase(Locale.ROOT);
        }
        return UNCLASSIFIED;
    }

    private static String requireTenant() {
        String tenantId = QuoteTenantResolver.currentTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException("A tenant claim is required", HttpStatus.FORBIDDEN, "TENANT_REQUIRED");
        }
        return tenantId;
    }

    private static Instant parseInstantBound(String raw, boolean endOfDay, String fieldName) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            try {
                LocalDate date = LocalDate.parse(trimmed);
                return endOfDay
                        ? date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusNanos(1)
                        : date.atStartOfDay(ZoneOffset.UTC).toInstant();
            } catch (DateTimeParseException ex) {
                throw new BusinessException(
                        "Invalid ISO-8601 date/instant for '" + fieldName + "': " + trimmed,
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_ERROR");
            }
        }
    }

    private static void validateDateRange(Instant from, Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(
                    "'from' must not be after 'to'",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR");
        }
    }

    private static DealType parseDealType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return DealType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Invalid dealType '" + raw.trim() + "'",
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR");
        }
    }

    private static String normalizeOptional(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private static String normalizeCurrencyFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeCurrencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return UNKNOWN_CURRENCY;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeLabel(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean matchesDateRange(Instant timestamp, Instant from, Instant to) {
        if (from == null && to == null) {
            return true;
        }
        if (timestamp == null) {
            return false;
        }
        if (from != null && timestamp.isBefore(from)) {
            return false;
        }
        return to == null || !timestamp.isAfter(to);
    }

    private static boolean matchesIgnoreCase(String value, String filter) {
        if (filter == null) {
            return true;
        }
        return value != null && value.trim().equalsIgnoreCase(filter);
    }

    private static boolean matchesExact(String value, String filter) {
        if (filter == null) {
            return true;
        }
        return value != null && value.trim().equals(filter);
    }

    private static boolean matchesProduct(QuoteFact quote, String productId) {
        if (productId == null) {
            return true;
        }
        if (quote.lines() == null || quote.lines().isEmpty()) {
            return false;
        }
        return quote.lines().stream()
                .anyMatch(line -> line.productExternalId() != null
                        && line.productExternalId().trim().equalsIgnoreCase(productId));
    }

    private static BigDecimal nonNegative(BigDecimal value) {
        if (value == null || value.compareTo(BigDecimal.ZERO) < 0) {
            return BigDecimal.ZERO;
        }
        return value;
    }

    private static BigDecimal clampPercent(BigDecimal value) {
        if (value == null || value.compareTo(BigDecimal.ZERO) <= 0) {
            return ZERO;
        }
        if (value.compareTo(ONE_HUNDRED) >= 0) {
            return ONE_HUNDRED;
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private record ErosionObservation(
            Long quoteId,
            BigDecimal gross,
            BigDecimal discount,
            BigDecimal net,
            BigDecimal guidanceDiscountPercent,
            BigDecimal marginPercent,
            boolean isLine) {
    }

    private static final class ErosionAccumulator {
        private final Set<Long> quoteIds = new HashSet<>();
        private long anonymousQuoteCount = 0L;
        private long lineCount = 0L;
        private BigDecimal grossSum = BigDecimal.ZERO;
        private BigDecimal discountSum = BigDecimal.ZERO;
        private BigDecimal netSum = BigDecimal.ZERO;
        private BigDecimal guidanceDiscountAmountSum = BigDecimal.ZERO;
        private BigDecimal marginSum = BigDecimal.ZERO;
        private long marginSamples = 0L;

        void record(ErosionObservation obs) {
            if (obs.quoteId() != null) {
                quoteIds.add(obs.quoteId());
            } else {
                anonymousQuoteCount++;
            }
            if (obs.isLine()) {
                lineCount++;
            }
            grossSum = grossSum.add(obs.gross());
            discountSum = discountSum.add(obs.discount());
            netSum = netSum.add(obs.net());
            BigDecimal guidanceAmount = obs.gross()
                    .multiply(obs.guidanceDiscountPercent())
                    .divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
            guidanceDiscountAmountSum = guidanceDiscountAmountSum.add(guidanceAmount);
            if (obs.marginPercent() != null) {
                marginSum = marginSum.add(obs.marginPercent());
                marginSamples++;
            }
        }

        ErosionGroup toGroup(String key) {
            long quoteCount = quoteIds.size() + anonymousQuoteCount;
            BigDecimal gross = grossSum.setScale(2, RoundingMode.HALF_UP);
            BigDecimal discount = discountSum.setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = netSum.setScale(2, RoundingMode.HALF_UP);

            BigDecimal realizedRate = grossSum.compareTo(BigDecimal.ZERO) > 0
                    ? clampPercent(discountSum.multiply(BigDecimal.valueOf(100))
                            .divide(grossSum, 4, RoundingMode.HALF_UP))
                    : ZERO;
            BigDecimal guidanceRate = grossSum.compareTo(BigDecimal.ZERO) > 0
                    ? clampPercent(guidanceDiscountAmountSum.multiply(BigDecimal.valueOf(100))
                            .divide(grossSum, 4, RoundingMode.HALF_UP))
                    : ZERO;
            BigDecimal erosionScore = clampPercent(realizedRate.subtract(guidanceRate));
            BigDecimal avgMargin = marginSamples > 0
                    ? marginSum.divide(BigDecimal.valueOf(marginSamples), 2, RoundingMode.HALF_UP)
                    : null;

            return new ErosionGroup(
                    key,
                    quoteCount,
                    lineCount,
                    gross,
                    discount,
                    net,
                    realizedRate,
                    guidanceRate,
                    erosionScore,
                    avgMargin
            );
        }
    }
}
