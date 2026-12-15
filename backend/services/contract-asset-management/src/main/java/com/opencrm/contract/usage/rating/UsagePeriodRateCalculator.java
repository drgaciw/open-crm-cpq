package com.opencrm.contract.usage.rating;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * DRG-471 ([BC-09-03]) pure, deterministic per-period usage rating calculator.
 *
 * <p>Matches {@code DRG-337} ({@code RateTierEvaluator} and {@code REQ-usage-tier-rating.md})
 * bracket, precision, and rounding semantics:
 * <ul>
 *   <li>Contiguous tiers starting at {@code 0}: Tier 1 covers {@code [0, upperBound]} (unbounded if
 *       {@code upperBound == null}); subsequent tiers cover {@code (lowerBound, upperBound]}.</li>
 *   <li>{@link UsageTierModel#GRADUATED}: marginal slice per bracket ({@code sliceQty * unitRate + flatFee}
 *       when {@code sliceQty > 0}).</li>
 *   <li>{@link UsageTierModel#VOLUME}: all units rated at the single matching bracket's {@code unitRate}
 *       plus {@code flatFee}.</li>
 *   <li>{@link UsageTierModel#STAIRSTEP}: flat bracket {@code flatFee} for the single matching tier.</li>
 *   <li>Strict {@link BigDecimal} {@link RoundingMode#HALF_UP}: scale 4 for quantities and unit rates,
 *       scale 2 for monetary amounts.</li>
 *   <li>Enforces frozen-period immutability ({@link UsageRatingException#PERIOD_FROZEN}, HTTP 409).</li>
 *   <li>Produces an order-independent 64-character lowercase hex SHA-256 {@code traceDigest}.</li>
 * </ul>
 */
public final class UsagePeriodRateCalculator {

    /** Signed REQ-PRC-002 per-tier scale-2 HALF_UP rounding (default for backward compatibility). */
    public static final String ROUNDING_POLICY_V1 = "v1";
    /** ISO 4217 per-currency minor-unit per-tier HALF_UP rounding matching pricing-service {@code CurrencyRounding}. */
    public static final String ROUNDING_POLICY_V2 = "v2";
    public static final String DEFAULT_ROUNDING_POLICY_VERSION = ROUNDING_POLICY_V1;
    public static final int MAX_SUPPORTED_AMOUNT_SCALE = 4;

    public static final int UNIT_RATE_SCALE = 4;
    public static final int QUANTITY_SCALE = 4;
    public static final int AMOUNT_SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private static final BigDecimal ZERO_QTY = BigDecimal.ZERO.setScale(QUANTITY_SCALE, ROUNDING);
    private static final BigDecimal ZERO_UNIT = BigDecimal.ZERO.setScale(UNIT_RATE_SCALE, ROUNDING);

    private static final Comparator<UsageObservation> CANONICAL_OBSERVATION_ORDER = Comparator
            .comparing((UsageObservation observation) -> observation.usageRecordId(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(observation -> observation.windowStart(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(observation -> observation.windowEnd(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(observation -> observation.quantity(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(observation -> observation.lateArrival());

    private UsagePeriodRateCalculator() {
    }

    /** Normalizes a rounding policy version ({@code null} defaults to {@code v1}; unknown or blank fails closed). */
    public static String normalizeRoundingPolicyVersion(String rawVersion) {
        if (rawVersion == null) {
            return DEFAULT_ROUNDING_POLICY_VERSION;
        }
        String trimmed = rawVersion.trim();
        if (ROUNDING_POLICY_V1.equals(trimmed) || ROUNDING_POLICY_V2.equals(trimmed)) {
            return trimmed;
        }
        throw UsageRatingException.invalidSchedule(
                "Unsupported roundingPolicyVersion: '" + rawVersion + "'; supported versions are 'v1', 'v2'");
    }

    /**
     * Resolves the authoritative monetary scale for evaluating / replaying a pinned schedule under
     * {@code (currencyCode, roundingPolicyVersion)} with exact parity to {@code pricing-service}'s
     * {@code RateTierEvaluator#resolveAmountScale}.
     *
     * <p>Persisted pre-V27/V1_46 legacy {@code v1} schedules ({@code currencyCode ~ '^[A-Z]{3}$'}, including
     * legacy {@code JPY}/{@code KWD} schedules) continue to replay byte-for-byte with signed scale-2
     * {@code HALF_UP} rounding; {@code v2} requires a valid ISO 4217 currency with {@code 0..4} minor units.</p>
     */
    public static int resolveAmountScale(String currencyCode, String roundingPolicyVersion) {
        String version = normalizeRoundingPolicyVersion(roundingPolicyVersion);
        if (currencyCode == null || !currencyCode.trim().matches("^[A-Z]{3}$")) {
            throw UsageRatingException.invalidSchedule("currencyCode must be three upper-case letters, got: " + currencyCode);
        }
        if (ROUNDING_POLICY_V1.equals(version)) {
            return AMOUNT_SCALE;
        }
        Currency currency;
        try {
            currency = Currency.getInstance(currencyCode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw UsageRatingException.invalidSchedule("Unknown ISO 4217 currencyCode: " + currencyCode);
        }
        int isoDigits = currency.getDefaultFractionDigits();
        if (isoDigits < 0 || isoDigits > MAX_SUPPORTED_AMOUNT_SCALE) {
            throw UsageRatingException.invalidSchedule("Currency " + currencyCode + " minor units (" + isoDigits
                    + ") are not supported for usage rating");
        }
        return isoDigits;
    }

    /**
     * Validates and normalizes a pinned tier list into ascending {@code tierOrder} order.
     *
     * @throws UsageRatingException HTTP 400 {@value UsageRatingException#INVALID_SCHEDULE} on invalid tiers.
     */
    public static List<PinnedRateTier> validateAndNormalizeTiers(List<PinnedRateTier> rawTiers) {
        return validateAndNormalizeTiers(rawTiers, AMOUNT_SCALE);
    }

    /**
     * Validates and normalizes a pinned tier list into ascending {@code tierOrder} order with {@code flatFee}
     * scaled to {@code amountScale}.
     */
    public static List<PinnedRateTier> validateAndNormalizeTiers(List<PinnedRateTier> rawTiers, int amountScale) {
        if (amountScale < 0 || amountScale > MAX_SUPPORTED_AMOUNT_SCALE) {
            throw UsageRatingException.invalidSchedule("Unsupported amount scale: " + amountScale);
        }
        if (rawTiers == null || rawTiers.isEmpty()) {
            throw UsageRatingException.invalidSchedule("Rate tier schedule must define at least one tier");
        }
        Set<Integer> seenOrders = new HashSet<>();
        for (PinnedRateTier tier : rawTiers) {
            if (tier == null) {
                throw UsageRatingException.invalidSchedule("Rate tier entry must not be null");
            }
            if (tier.tierOrder() < 1) {
                throw UsageRatingException.invalidSchedule("tierOrder must be >= 1, got " + tier.tierOrder());
            }
            if (!seenOrders.add(tier.tierOrder())) {
                throw UsageRatingException.invalidSchedule("Duplicate tierOrder: " + tier.tierOrder());
            }
            if (tier.lowerBound() == null || tier.lowerBound().compareTo(BigDecimal.ZERO) < 0) {
                throw UsageRatingException.invalidSchedule(
                        "lowerBound must be non-negative for tier " + tier.tierOrder());
            }
            if (tier.upperBound() != null && tier.upperBound().compareTo(tier.lowerBound()) <= 0) {
                throw UsageRatingException.invalidSchedule(
                        "upperBound must be strictly greater than lowerBound for tier " + tier.tierOrder());
            }
            if (tier.unitRate() == null || tier.unitRate().compareTo(BigDecimal.ZERO) < 0) {
                throw UsageRatingException.invalidSchedule(
                        "unitRate must be non-negative for tier " + tier.tierOrder());
            }
            BigDecimal fee = tier.flatFee() == null ? BigDecimal.ZERO : tier.flatFee();
            if (fee.compareTo(BigDecimal.ZERO) < 0) {
                throw UsageRatingException.invalidSchedule(
                        "flatFee must be non-negative for tier " + tier.tierOrder());
            }
        }

        List<PinnedRateTier> sorted = rawTiers.stream()
                .sorted(Comparator.comparingInt((PinnedRateTier pinnedRateTier) -> pinnedRateTier.tierOrder()))
                .map(t -> new PinnedRateTier(
                        t.tierOrder(),
                        t.lowerBound().setScale(QUANTITY_SCALE, ROUNDING),
                        t.upperBound() == null ? null : t.upperBound().setScale(QUANTITY_SCALE, ROUNDING),
                        t.unitRate().setScale(UNIT_RATE_SCALE, ROUNDING),
                        (t.flatFee() == null ? BigDecimal.ZERO : t.flatFee()).setScale(amountScale, ROUNDING)))
                .toList();

        if (sorted.getFirst().lowerBound().compareTo(BigDecimal.ZERO) != 0) {
            throw UsageRatingException.invalidSchedule("First tier must start at lowerBound 0, got "
                    + sorted.getFirst().lowerBound().stripTrailingZeros().toPlainString());
        }

        for (int i = 1; i < sorted.size(); i++) {
            PinnedRateTier prev = sorted.get(i - 1);
            PinnedRateTier curr = sorted.get(i);
            if (prev.upperBound() == null) {
                throw UsageRatingException.invalidSchedule(
                        "Only the final tier may have an unbounded (null) upperBound; tier "
                                + prev.tierOrder() + " is followed by tier " + curr.tierOrder());
            }
            if (prev.upperBound().compareTo(curr.lowerBound()) != 0) {
                throw UsageRatingException.invalidSchedule("Tiers must be contiguous: tier " + prev.tierOrder()
                        + " upperBound (" + prev.upperBound().stripTrailingZeros().toPlainString()
                        + ") != tier " + curr.tierOrder() + " lowerBound ("
                        + curr.lowerBound().stripTrailingZeros().toPlainString() + ")");
            }
        }

        return sorted;
    }

    /**
     * Deterministically rates usage observations overlapping the billing period against the pinned rate schedule.
     */
    public static UsageRatingResult rate(UsageRatingInput input) {
        if (input == null) {
            throw UsageRatingException.invalidInput("UsageRatingInput is required");
        }
        if (input.periodFrozen()) {
            throw UsageRatingException.periodFrozen(
                    "Billing period is frozen and cannot be re-rated: "
                            + input.billingPeriodStart() + ".." + input.billingPeriodEnd());
        }
        if (input.billingPeriodStart() == null || input.billingPeriodEnd() == null) {
            throw UsageRatingException.invalidInput("billingPeriodStart and billingPeriodEnd are required");
        }
        if (input.billingPeriodEnd().isBefore(input.billingPeriodStart())) {
            throw UsageRatingException.invalidInput(
                    "billingPeriodEnd must not precede billingPeriodStart");
        }
        PinnedRateSchedule schedule = input.schedule();
        if (schedule == null) {
            throw UsageRatingException.invalidSchedule("PinnedRateSchedule is required");
        }
        if (schedule.tierModel() == null) {
            throw UsageRatingException.invalidSchedule("tierModel is required");
        }
        if (schedule.currencyCode() == null || schedule.currencyCode().isBlank()) {
            throw UsageRatingException.invalidSchedule("currencyCode is required");
        }

        String roundingPolicyVersion = normalizeRoundingPolicyVersion(schedule.roundingPolicyVersion());
        int amountScale = resolveAmountScale(schedule.currencyCode(), roundingPolicyVersion);
        BigDecimal zeroAmount = BigDecimal.ZERO.setScale(amountScale, ROUNDING);

        List<PinnedRateTier> tiers = validateAndNormalizeTiers(schedule.tiers(), amountScale);

        Instant periodStartInstant = input.billingPeriodStart().atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant periodEndExclusive = input.billingPeriodEnd().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        List<UsageObservation> rawObservations = input.observations() == null ? List.of() : input.observations();
        List<UsageObservation> included = new ArrayList<>();
        int excludedLateCount = 0;

        for (UsageObservation obs : rawObservations) {
            validateObservation(obs);
            boolean overlapsPeriod = obs.windowEnd().isAfter(periodStartInstant)
                    && obs.windowStart().isBefore(periodEndExclusive);
            if (!overlapsPeriod) {
                continue;
            }
            if (obs.lateArrival() && !input.includeLateArrivals()) {
                excludedLateCount++;
                continue;
            }
            included.add(obs);
        }

        // Canonical sort ensures sum & traceDigest are invariant across input observation ordering.
        included.sort(CANONICAL_OBSERVATION_ORDER);

        BigDecimal totalQuantity = ZERO_QTY;
        for (UsageObservation obs : included) {
            totalQuantity = totalQuantity.add(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING));
        }
        totalQuantity = totalQuantity.setScale(QUANTITY_SCALE, ROUNDING);

        PinnedRateTier topTier = tiers.getLast();
        if (topTier.upperBound() != null && totalQuantity.compareTo(topTier.upperBound()) > 0) {
            throw UsageRatingException.invalidQuantity(
                    "Total period quantity (" + totalQuantity.stripTrailingZeros().toPlainString()
                            + ") exceeds maximum schedule upperBound ("
                            + topTier.upperBound().stripTrailingZeros().toPlainString() + ")");
        }

        List<RatedTierSlice> slices = new ArrayList<>();
        BigDecimal ratedAmount;
        BigDecimal effectiveUnitRate;

        switch (schedule.tierModel()) {
            case GRADUATED -> {
                BigDecimal runningTotal = zeroAmount;
                for (PinnedRateTier tier : tiers) {
                    if (totalQuantity.compareTo(tier.lowerBound()) <= 0) {
                        continue;
                    }
                    BigDecimal effectiveUpper = tier.upperBound() == null
                            ? totalQuantity
                            : totalQuantity.min(tier.upperBound());
                    BigDecimal sliceQty = effectiveUpper.subtract(tier.lowerBound())
                            .setScale(QUANTITY_SCALE, ROUNDING);
                    if (sliceQty.compareTo(BigDecimal.ZERO) <= 0) {
                        continue;
                    }
                    BigDecimal tierAmount = sliceQty.multiply(tier.unitRate())
                            .add(tier.flatFee())
                            .setScale(amountScale, ROUNDING);
                    runningTotal = runningTotal.add(tierAmount).setScale(amountScale, ROUNDING);
                    slices.add(new RatedTierSlice(
                            tier.tierOrder(),
                            tier.lowerBound(),
                            tier.upperBound(),
                            sliceQty,
                            tier.unitRate(),
                            tier.flatFee(),
                            tierAmount));
                }
                ratedAmount = runningTotal;
                effectiveUnitRate = computeEffectiveUnitRate(ratedAmount, totalQuantity);
            }
            case VOLUME -> {
                PinnedRateTier matched = findMatchingBracket(tiers, totalQuantity);
                BigDecimal tierAmount = totalQuantity.multiply(matched.unitRate())
                        .add(matched.flatFee())
                        .setScale(amountScale, ROUNDING);
                ratedAmount = tierAmount;
                effectiveUnitRate = computeEffectiveUnitRate(ratedAmount, totalQuantity);
                slices.add(new RatedTierSlice(
                        matched.tierOrder(),
                        matched.lowerBound(),
                        matched.upperBound(),
                        totalQuantity,
                        matched.unitRate(),
                        matched.flatFee(),
                        tierAmount));
            }
            case STAIRSTEP -> {
                PinnedRateTier matched = findMatchingBracket(tiers, totalQuantity);
                BigDecimal tierAmount = matched.flatFee().setScale(amountScale, ROUNDING);
                ratedAmount = tierAmount;
                effectiveUnitRate = computeEffectiveUnitRate(ratedAmount, totalQuantity);
                slices.add(new RatedTierSlice(
                        matched.tierOrder(),
                        matched.lowerBound(),
                        matched.upperBound(),
                        totalQuantity,
                        ZERO_UNIT,
                        matched.flatFee(),
                        tierAmount));
            }
            default -> throw UsageRatingException.invalidSchedule("Unsupported tierModel: " + schedule.tierModel());
        }

        List<RatedTierSlice> immutableSlices = List.copyOf(slices);
        String traceDigest = computeTraceDigest(
                input, schedule, roundingPolicyVersion, tiers, included, excludedLateCount,
                totalQuantity, ratedAmount, effectiveUnitRate, immutableSlices);

        return new UsageRatingResult(
                totalQuantity,
                included.size(),
                excludedLateCount,
                ratedAmount,
                effectiveUnitRate,
                schedule.currencyCode(),
                schedule.tierModel(),
                schedule.rateScheduleUuid(),
                schedule.rateScheduleVersion(),
                immutableSlices,
                traceDigest,
                roundingPolicyVersion);
    }

    private static void validateObservation(UsageObservation obs) {
        if (obs == null) {
            throw UsageRatingException.invalidInput("UsageObservation must not be null");
        }
        if (obs.quantity() == null || obs.quantity().compareTo(BigDecimal.ZERO) < 0) {
            throw UsageRatingException.invalidQuantity("Observation quantity must be non-negative");
        }
        if (obs.windowStart() == null || obs.windowEnd() == null) {
            throw UsageRatingException.invalidInput("Observation windowStart and windowEnd are required");
        }
        if (!obs.windowEnd().isAfter(obs.windowStart())) {
            throw UsageRatingException.invalidInput("Observation windowEnd must be strictly after windowStart");
        }
    }

    private static PinnedRateTier findMatchingBracket(List<PinnedRateTier> tiers, BigDecimal quantity) {
        for (int i = 0; i < tiers.size(); i++) {
            PinnedRateTier tier = tiers.get(i);
            boolean aboveLower = (i == 0)
                    ? quantity.compareTo(tier.lowerBound()) >= 0
                    : quantity.compareTo(tier.lowerBound()) > 0;
            boolean withinUpper = tier.upperBound() == null || quantity.compareTo(tier.upperBound()) <= 0;
            if (aboveLower && withinUpper) {
                return tier;
            }
        }
        throw UsageRatingException.invalidQuantity(
                "No matching rate tier for quantity " + quantity.stripTrailingZeros().toPlainString());
    }

    private static BigDecimal computeEffectiveUnitRate(BigDecimal totalAmount, BigDecimal quantity) {
        if (quantity.compareTo(BigDecimal.ZERO) == 0) {
            return ZERO_UNIT;
        }
        return totalAmount.divide(quantity, UNIT_RATE_SCALE, ROUNDING);
    }

    private static String computeTraceDigest(
            UsageRatingInput input,
            PinnedRateSchedule schedule,
            String roundingPolicyVersion,
            List<PinnedRateTier> tiers,
            List<UsageObservation> sortedIncluded,
            int excludedLateCount,
            BigDecimal totalQuantity,
            BigDecimal ratedAmount,
            BigDecimal effectiveUnitRate,
            List<RatedTierSlice> slices) {
        StringBuilder canonical = new StringBuilder(512);
        canonical.append("drg471-").append(roundingPolicyVersion).append('|')
                .append(uuidOrEmpty(input.tenantId())).append('|')
                .append(nullSafe(input.subscriptionId())).append('|')
                .append(nullSafe(input.contractId())).append('|')
                .append(input.billingPeriodStart()).append('|')
                .append(input.billingPeriodEnd()).append('|')
                .append(input.includeLateArrivals()).append('|')
                .append(nullSafe(schedule.rateScheduleUuid())).append('|')
                .append(schedule.rateScheduleVersion()).append('|')
                .append(nullSafe(schedule.metricCode())).append('|')
                .append(nullSafe(schedule.currencyCode())).append('|')
                .append(schedule.tierModel().name()).append('|')
                .append(sortedIncluded.size()).append('|')
                .append(excludedLateCount).append('|')
                .append(totalQuantity.toPlainString()).append('|')
                .append(ratedAmount.toPlainString()).append('|')
                .append(effectiveUnitRate.toPlainString());

        canonical.append("|TIERS:");
        for (PinnedRateTier tier : tiers) {
            canonical.append('[')
                    .append(tier.tierOrder()).append(',')
                    .append(tier.lowerBound().toPlainString()).append(',')
                    .append(tier.upperBound() == null ? "INF" : tier.upperBound().toPlainString()).append(',')
                    .append(tier.unitRate().toPlainString()).append(',')
                    .append(tier.flatFee().toPlainString())
                    .append(']');
        }

        canonical.append("|OBS:");
        for (UsageObservation obs : sortedIncluded) {
            canonical.append('[')
                    .append(uuidOrEmpty(obs.usageRecordId())).append(',')
                    .append(obs.quantity().setScale(QUANTITY_SCALE, ROUNDING).toPlainString()).append(',')
                    .append(obs.windowStart()).append(',')
                    .append(obs.windowEnd()).append(',')
                    .append(obs.lateArrival())
                    .append(']');
        }

        canonical.append("|SLICES:");
        for (RatedTierSlice slice : slices) {
            canonical.append('[')
                    .append(slice.tierOrder()).append(',')
                    .append(slice.quantityInTier().toPlainString()).append(',')
                    .append(slice.unitRate().toPlainString()).append(',')
                    .append(slice.flatFee().toPlainString()).append(',')
                    .append(slice.tierAmount().toPlainString())
                    .append(']');
        }

        return sha256Hex(canonical.toString());
    }

    static String sha256Hex(String canonical) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static String uuidOrEmpty(UUID id) {
        return id == null ? "" : id.toString();
    }
}
