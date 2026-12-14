package com.opencrm.crm.deal;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.crm.deal.WinLossForecastDtos.CorrelationBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.LossReasonBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.PipelineForecastResponse;
import com.opencrm.crm.deal.WinLossForecastDtos.StageForecastBucket;
import com.opencrm.crm.deal.WinLossForecastDtos.WinLossSummaryResponse;
import com.opencrm.crm.organization.Organization;
import com.opencrm.security.SecurityUtils;
import com.opencrm.security.UserContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * DRG-503 (BC-17-04) read-only win/loss correlation and weighted pipeline forecasting service.
 *
 * <p>Strictly obeys ADR-032 (D-04, D-06): aggregates ONLY frozen {@code baseAmount} converted to the
 * tenant's {@code baseCurrency}, NEVER adds mixed raw currencies 1:1, and explicitly surfaces
 * {@code unconvertedClosedCount} / {@code unconvertedOpenCount} / per-bucket {@code unconvertedCount}.
 */
@Service
@Transactional(readOnly = true)
public class WinLossForecastService {

    public static final String AUTHENTICATION_REQUIRED = "AUTHENTICATION_REQUIRED";
    public static final String TENANT_REQUIRED = "TENANT_REQUIRED";
    public static final String INVALID_DATE_RANGE = "INVALID_DATE_RANGE";

    static final int MIN_HISTORICAL_CALIBRATION_SAMPLE = 5;
    private static final BigDecimal SMALL_UPPER_BOUND = new BigDecimal("10000");
    private static final BigDecimal MID_UPPER_BOUND = new BigDecimal("50000");
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal ZERO_AMOUNT = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final BigDecimal ZERO_RATE = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
    private static final List<String> AMOUNT_BAND_ORDER = List.of("SMALL", "MID", "ENTERPRISE", "UNCONVERTED");
    private static final List<DealStage> OPEN_STAGES = List.of(
            DealStage.PROSPECTING,
            DealStage.QUALIFICATION,
            DealStage.NEEDS_ANALYSIS,
            DealStage.PROPOSAL,
            DealStage.NEGOTIATION);

    private final DealRepository dealRepository;
    private final DealCurrencyConverter currencyConverter;
    private final Clock clock;

    @Autowired
    public WinLossForecastService(
            DealRepository dealRepository,
            DealCurrencyConverter currencyConverter,
            ObjectProvider<Clock> clockProvider) {
        this(dealRepository, currencyConverter, clockProvider.getIfAvailable(Clock::systemUTC));
    }

    WinLossForecastService(DealRepository dealRepository, DealCurrencyConverter currencyConverter, Clock clock) {
        this.dealRepository = dealRepository;
        this.currencyConverter = currencyConverter;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public WinLossSummaryResponse analyzeWinLoss(LocalDate from, LocalDate to) {
        String tenantId = requireVerifiedTenant();
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException("from date must not be after to date", HttpStatus.BAD_REQUEST, INVALID_DATE_RANGE);
        }
        String baseCurrency = currencyConverter.baseCurrency();
        List<Deal> allActive = dealRepository.findAllByDeletedFalse();

        List<Deal> closed = new ArrayList<>();
        for (Deal deal : allActive) {
            if (deal == null || deal.isDeleted()) {
                continue;
            }
            if (deal.getStage() != DealStage.WON && deal.getStage() != DealStage.LOST) {
                continue;
            }
            LocalDate closeDate = resolveCloseDate(deal);
            if ((from != null || to != null) && closeDate == null) {
                continue;
            }
            if (from != null && closeDate.isBefore(from)) {
                continue;
            }
            if (to != null && closeDate.isAfter(to)) {
                continue;
            }
            closed.add(deal);
        }

        long wonCount = 0;
        long lostCount = 0;
        BigDecimal wonBaseAmount = ZERO_AMOUNT;
        BigDecimal lostBaseAmount = ZERO_AMOUNT;
        long unconvertedClosedCount = 0;
        long winCycleTotalDays = 0;
        long winCycleSamples = 0;
        long lossCycleTotalDays = 0;
        long lossCycleSamples = 0;

        Map<String, BucketAccumulator> segmentMap = new TreeMap<>();
        Map<String, BucketAccumulator> dealTypeMap = new TreeMap<>();
        Map<String, BucketAccumulator> amountBandMap = new LinkedHashMap<>();
        for (String band : AMOUNT_BAND_ORDER) {
            amountBandMap.put(band, new BucketAccumulator(band));
        }
        Map<String, BucketAccumulator> ownerMap = new TreeMap<>();
        Map<String, LossAccumulator> lossReasonMap = new TreeMap<>();

        for (Deal deal : closed) {
            boolean won = deal.getStage() == DealStage.WON;
            boolean converted = isConvertedToBase(deal, baseCurrency);
            BigDecimal baseAmt = converted ? scale2(deal.getBaseAmount()) : null;
            Long cycleDays = resolveCycleDays(deal);

            if (won) {
                wonCount++;
                if (converted) {
                    wonBaseAmount = wonBaseAmount.add(baseAmt);
                }
                if (cycleDays != null) {
                    winCycleTotalDays += cycleDays;
                    winCycleSamples++;
                }
            } else {
                lostCount++;
                if (converted) {
                    lostBaseAmount = lostBaseAmount.add(baseAmt);
                }
                if (cycleDays != null) {
                    lossCycleTotalDays += cycleDays;
                    lossCycleSamples++;
                }
                String reason = normalizeLabel(deal.getLostReason(), "UNSPECIFIED");
                lossReasonMap.computeIfAbsent(reason, LossAccumulator::new).record(baseAmt, converted);
            }
            if (!converted) {
                unconvertedClosedCount++;
            }

            String segment = resolveSegment(deal);
            String dealType = deal.getType() == null ? "UNSPECIFIED" : deal.getType().name();
            String amountBand = resolveAmountBand(baseAmt, converted);
            String owner = normalizeLabel(deal.getOwnerId(), "unassigned");

            segmentMap.computeIfAbsent(segment, BucketAccumulator::new).record(won, baseAmt, converted, cycleDays);
            dealTypeMap.computeIfAbsent(dealType, BucketAccumulator::new).record(won, baseAmt, converted, cycleDays);
            amountBandMap.get(amountBand).record(won, baseAmt, converted, cycleDays);
            ownerMap.computeIfAbsent(owner, BucketAccumulator::new).record(won, baseAmt, converted, cycleDays);
        }

        long totalClosed = wonCount + lostCount;
        BigDecimal overallWinRate = computeRate(wonCount, totalClosed);
        BigDecimal avgWinCycle = computeAverage(winCycleTotalDays, winCycleSamples);
        BigDecimal avgLossCycle = computeAverage(lossCycleTotalDays, lossCycleSamples);

        List<CorrelationBucket> amountBands = amountBandMap.values().stream()
                .filter(bucketAccumulator -> bucketAccumulator.hasDeals())
                .map(bucketAccumulator -> bucketAccumulator.toDto())
                .toList();

        return new WinLossSummaryResponse(
                tenantId,
                baseCurrency,
                totalClosed,
                wonCount,
                lostCount,
                overallWinRate,
                scale2(wonBaseAmount),
                scale2(lostBaseAmount),
                unconvertedClosedCount,
                avgWinCycle,
                avgLossCycle,
                toBuckets(segmentMap),
                toBuckets(dealTypeMap),
                amountBands,
                toBuckets(ownerMap),
                lossReasonMap.values().stream().map(lossAccumulator -> lossAccumulator.toDto()).toList());
    }

    public PipelineForecastResponse forecastPipeline(LocalDate targetCloseBefore) {
        String tenantId = requireVerifiedTenant();
        String baseCurrency = currencyConverter.baseCurrency();
        List<Deal> allActive = dealRepository.findAllByDeletedFalse();

        long historicalWon = 0;
        long historicalClosed = 0;
        List<Deal> openDeals = new ArrayList<>();

        for (Deal deal : allActive) {
            if (deal == null || deal.isDeleted()) {
                continue;
            }
            if (deal.getStage() == DealStage.WON) {
                historicalWon++;
                historicalClosed++;
            } else if (deal.getStage() == DealStage.LOST) {
                historicalClosed++;
            } else if (deal.getStage() != null) {
                if (targetCloseBefore != null) {
                    LocalDate expected = deal.getExpectedCloseDate();
                    if (expected == null || expected.isAfter(targetCloseBefore)) {
                        continue;
                    }
                }
                openDeals.add(deal);
            }
        }

        BigDecimal historicalWinRate = historicalClosed >= MIN_HISTORICAL_CALIBRATION_SAMPLE
                ? computeRate(historicalWon, historicalClosed)
                : null;

        Map<DealStage, StageAccumulator> byStage = new EnumMap<>(DealStage.class);
        for (DealStage stage : OPEN_STAGES) {
            byStage.put(stage, new StageAccumulator(stage));
        }

        long openCount = 0;
        long unconvertedOpenCount = 0;
        BigDecimal unweightedTotal = ZERO_AMOUNT;
        BigDecimal weightedTotal = ZERO_AMOUNT;
        BigDecimal adjustedTotal = ZERO_AMOUNT;

        for (Deal deal : openDeals) {
            StageAccumulator stageAcc = byStage.get(deal.getStage());
            if (stageAcc == null) {
                continue;
            }
            openCount++;
            boolean converted = isConvertedToBase(deal, baseCurrency);
            int probPct = effectiveProbabilityPct(deal);
            BigDecimal probFraction = BigDecimal.valueOf(probPct).divide(ONE_HUNDRED, 4, RoundingMode.HALF_UP);

            if (converted) {
                BigDecimal baseAmt = scale2(deal.getBaseAmount());
                BigDecimal weighted = baseAmt.multiply(probFraction).setScale(2, RoundingMode.HALF_UP);
                BigDecimal adjustedProb = historicalWinRate == null
                        ? probFraction
                        : probFraction.add(historicalWinRate).divide(TWO, 4, RoundingMode.HALF_UP);
                BigDecimal adjusted = baseAmt.multiply(adjustedProb).setScale(2, RoundingMode.HALF_UP);

                unweightedTotal = unweightedTotal.add(baseAmt);
                weightedTotal = weightedTotal.add(weighted);
                adjustedTotal = adjustedTotal.add(adjusted);
                stageAcc.recordConverted(baseAmt, weighted);
            } else {
                unconvertedOpenCount++;
                stageAcc.recordUnconverted();
            }
        }

        List<StageForecastBucket> stageBuckets = OPEN_STAGES.stream()
                .map(byStage::get)
                .map(stageAccumulator -> stageAccumulator.toDto())
                .toList();

        return new PipelineForecastResponse(
                tenantId,
                baseCurrency,
                openCount,
                unconvertedOpenCount,
                scale2(unweightedTotal),
                scale2(weightedTotal),
                scale2(adjustedTotal),
                historicalWinRate,
                stageBuckets,
                clock.instant());
    }

    private static String requireVerifiedTenant() {
        UserContext user = SecurityUtils.getCurrentUser()
                .orElseThrow(() -> new BusinessException(
                        "An authenticated user is required for deal analytics",
                        HttpStatus.UNAUTHORIZED,
                        AUTHENTICATION_REQUIRED));
        String tenantId = user.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException(
                    "Verified tenant claim (tid) is required",
                    HttpStatus.FORBIDDEN,
                    TENANT_REQUIRED);
        }
        return tenantId.trim();
    }

    /**
     * ADR-032 D-04 & D-06: only deals with a non-null {@code baseAmount} converted to the tenant's
     * {@code baseCurrency} participate in base-currency totals. Missing or cross-base deals are counted
     * as unconverted and never aggregated 1:1 from raw {@code amount}.
     */
    static boolean isConvertedToBase(Deal deal, String expectedBaseCurrency) {
        if (deal.getBaseAmount() == null) {
            return false;
        }
        if (deal.getBaseCurrency() != null && !deal.getBaseCurrency().isBlank()) {
            return expectedBaseCurrency.equalsIgnoreCase(deal.getBaseCurrency().trim());
        }
        return deal.getCurrency() == null || expectedBaseCurrency.equalsIgnoreCase(deal.getCurrency().trim());
    }

    static int canonicalStageProbabilityPct(DealStage stage) {
        return switch (stage) {
            case PROSPECTING -> 10;
            case QUALIFICATION -> 20;
            case NEEDS_ANALYSIS -> 40;
            case PROPOSAL -> 60;
            case NEGOTIATION -> 80;
            case WON -> 100;
            case LOST -> 0;
        };
    }

    private static int effectiveProbabilityPct(Deal deal) {
        Integer raw = deal.getProbability();
        if (raw == null) {
            return canonicalStageProbabilityPct(deal.getStage());
        }
        return Math.max(0, Math.min(100, raw));
    }

    private static LocalDate resolveCloseDate(Deal deal) {
        if (deal.getActualCloseDate() != null) {
            return deal.getActualCloseDate();
        }
        Instant ts = deal.getStage() == DealStage.WON ? deal.getWonAt() : deal.getLostAt();
        if (ts == null) {
            ts = deal.getUpdatedAt();
        }
        return ts == null ? null : ts.atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static Long resolveCycleDays(Deal deal) {
        if (deal.getCreatedAt() == null) {
            return null;
        }
        LocalDate closeDate = resolveCloseDate(deal);
        if (closeDate == null) {
            return null;
        }
        LocalDate createdDate = deal.getCreatedAt().atZone(ZoneOffset.UTC).toLocalDate();
        return Math.max(0L, ChronoUnit.DAYS.between(createdDate, closeDate));
    }

    private static String resolveSegment(Deal deal) {
        Organization org = deal.getOrganization();
        if (org == null) {
            return "UNSPECIFIED";
        }
        if (org.getIndustry() != null && !org.getIndustry().isBlank()) {
            return org.getIndustry().trim();
        }
        if (org.getType() != null) {
            return org.getType().name();
        }
        return "UNSPECIFIED";
    }

    private static String resolveAmountBand(BigDecimal baseAmount, boolean converted) {
        if (!converted || baseAmount == null) {
            return "UNCONVERTED";
        }
        if (baseAmount.compareTo(SMALL_UPPER_BOUND) < 0) {
            return "SMALL";
        }
        if (baseAmount.compareTo(MID_UPPER_BOUND) < 0) {
            return "MID";
        }
        return "ENTERPRISE";
    }

    private static String normalizeLabel(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static BigDecimal computeRate(long numerator, long denominator) {
        if (denominator <= 0) {
            return ZERO_RATE;
        }
        return BigDecimal.valueOf(numerator)
                .divide(BigDecimal.valueOf(denominator), 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal computeAverage(long total, long count) {
        if (count <= 0) {
            return ZERO_AMOUNT;
        }
        return BigDecimal.valueOf(total)
                .divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value == null ? ZERO_AMOUNT : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static List<CorrelationBucket> toBuckets(Map<String, BucketAccumulator> map) {
        return map.values().stream().map(bucketAccumulator -> bucketAccumulator.toDto()).toList();
    }

    private static final class BucketAccumulator {
        private final String dimensionValue;
        private long wonCount;
        private long lostCount;
        private BigDecimal wonBaseAmount = ZERO_AMOUNT;
        private long cycleTotalDays;
        private long cycleSamples;
        private long unconvertedCount;

        private BucketAccumulator(String dimensionValue) {
            this.dimensionValue = dimensionValue;
        }

        private void record(boolean won, BigDecimal baseAmount, boolean converted, Long cycleDays) {
            if (won) {
                wonCount++;
                if (converted && baseAmount != null) {
                    wonBaseAmount = wonBaseAmount.add(baseAmount);
                }
            } else {
                lostCount++;
            }
            if (!converted) {
                unconvertedCount++;
            }
            if (cycleDays != null) {
                cycleTotalDays += cycleDays;
                cycleSamples++;
            }
        }

        private boolean hasDeals() {
            return (wonCount + lostCount) > 0;
        }

        private CorrelationBucket toDto() {
            return new CorrelationBucket(
                    dimensionValue,
                    wonCount,
                    lostCount,
                    computeRate(wonCount, wonCount + lostCount),
                    scale2(wonBaseAmount),
                    computeAverage(cycleTotalDays, cycleSamples),
                    unconvertedCount);
        }
    }

    private static final class LossAccumulator {
        private final String reason;
        private long lostCount;
        private BigDecimal lostBaseAmount = ZERO_AMOUNT;
        private long unconvertedCount;

        private LossAccumulator(String reason) {
            this.reason = reason;
        }

        private void record(BigDecimal baseAmount, boolean converted) {
            lostCount++;
            if (converted && baseAmount != null) {
                lostBaseAmount = lostBaseAmount.add(baseAmount);
            } else {
                unconvertedCount++;
            }
        }

        private LossReasonBucket toDto() {
            return new LossReasonBucket(reason, lostCount, scale2(lostBaseAmount), unconvertedCount);
        }
    }

    private static final class StageAccumulator {
        private final DealStage stage;
        private long dealCount;
        private long unconvertedCount;
        private BigDecimal unweightedBaseAmount = ZERO_AMOUNT;
        private BigDecimal weightedBaseAmount = ZERO_AMOUNT;

        private StageAccumulator(DealStage stage) {
            this.stage = stage;
        }

        private void recordConverted(BigDecimal baseAmount, BigDecimal weighted) {
            dealCount++;
            unweightedBaseAmount = unweightedBaseAmount.add(baseAmount);
            weightedBaseAmount = weightedBaseAmount.add(weighted);
        }

        private void recordUnconverted() {
            dealCount++;
            unconvertedCount++;
        }

        private StageForecastBucket toDto() {
            BigDecimal canonicalProb = BigDecimal.valueOf(canonicalStageProbabilityPct(stage))
                    .divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
            return new StageForecastBucket(
                    stage,
                    dealCount,
                    unconvertedCount,
                    canonicalProb,
                    scale2(unweightedBaseAmount),
                    scale2(weightedBaseAmount));
        }
    }
}
