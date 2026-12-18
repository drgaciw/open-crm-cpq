package com.opencrm.pricing.ratetier;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.pricing.procedure.PriceElement;
import com.opencrm.pricing.procedure.ProcedureStageType;
import com.opencrm.pricing.waterfall.WaterfallStepType;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * Pure, deterministic quoting-time usage-tier rating evaluator (DRG-337 / BC-03-12).
 *
 * <p>Explicitly separated from ADR-023 D-07/D-09 price ramping and {@code usage-overage-charge.drl}.</p>
 *
 * <p>Tier boundary semantics for contiguous brackets starting at {@code 0}:
 * <ul>
 *   <li>Tier 1 covers {@code [0, upperBound]} (inclusive at both ends; unbounded when {@code upperBound == null}).</li>
 *   <li>Subsequent tiers {@code k > 1} cover {@code (lowerBound, upperBound]} where
 *       {@code lowerBound == prev.upperBound}.</li>
 *   <li>{@link RateTierModel#GRADUATED}: marginal slice per bracket —
 *       {@code sliceQty * unitRate + flatFee} when {@code sliceQty > 0}.</li>
 *   <li>{@link RateTierModel#VOLUME}: all units rated at the single matching bracket's
 *       {@code unitRate} plus {@code flatFee}.</li>
 *   <li>{@link RateTierModel#STAIRSTEP}: flat bracket {@code flatFee} for the single matching tier.</li>
 * </ul>
 * All monetary amounts use {@link BigDecimal} with {@link RoundingMode#HALF_UP} at scale {@code 2};
 * unit rates and effective unit rates use scale {@code 4}.</p>
 */
public final class RateTierEvaluator {

    public static final String INVALID_SCHEDULE_CODE = "INVALID_RATE_TIER_SCHEDULE";
    public static final String INVALID_QUANTITY_CODE = "INVALID_USAGE_QUANTITY";

    /** Signed REQ-PRC-002 per-tier scale-2 HALF_UP rounding (default for backward compatibility). */
    public static final String ROUNDING_POLICY_V1 = "v1";
    /** ISO 4217 per-currency minor-unit per-tier HALF_UP rounding via {@link CurrencyRounding}. */
    public static final String ROUNDING_POLICY_V2 = "v2";
    public static final String DEFAULT_ROUNDING_POLICY_VERSION = ROUNDING_POLICY_V1;
    public static final int MAX_SUPPORTED_AMOUNT_SCALE = 4;

    public static final int UNIT_RATE_SCALE = 4;
    public static final int QUANTITY_SCALE = 4;
    public static final int AMOUNT_SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private static final BigDecimal ZERO_UNIT = BigDecimal.ZERO.setScale(UNIT_RATE_SCALE, ROUNDING);

    private RateTierEvaluator() {
    }

    /** Immutable pure input representing one schedule for deterministic evaluation. */
    public record ScheduleSnapshot(
            String scheduleUuid,
            int scheduleVersion,
            String tenantId,
            String productExternalId,
            String metricCode,
            String currencyCode,
            RateTierModel tierModel,
            String unitOfMeasure,
            LocalDate validFrom,
            LocalDate validTo,
            List<TierSpec> tiers,
            String roundingPolicyVersion) {

        /** Backward-compatible 11-argument constructor defaulting {@code roundingPolicyVersion} to {@code v1}. */
        public ScheduleSnapshot(
                String scheduleUuid,
                int scheduleVersion,
                String tenantId,
                String productExternalId,
                String metricCode,
                String currencyCode,
                RateTierModel tierModel,
                String unitOfMeasure,
                LocalDate validFrom,
                LocalDate validTo,
                List<TierSpec> tiers) {
            this(scheduleUuid, scheduleVersion, tenantId, productExternalId, metricCode, currencyCode,
                    tierModel, unitOfMeasure, validFrom, validTo, tiers, DEFAULT_ROUNDING_POLICY_VERSION);
        }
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
        throw invalidSchedule("Unsupported roundingPolicyVersion: '" + rawVersion + "'; supported versions are 'v1', 'v2'");
    }

    /**
     * Resolves the authoritative monetary scale for **creating a new** schedule under
     * {@code (currencyCode, roundingPolicyVersion)}.
     *
     * <ul>
     *   <li>{@code v1}: fixed per-tier scale-2 rounding (signed {@code REQ-PRC-002}); new schedules require an
     *       ISO 4217 currency with 2 minor units (non-2-decimal currencies such as {@code JPY} or {@code KWD}
     *       fail closed and must select {@code v2}).</li>
     *   <li>{@code v2}: ISO 4217 minor-unit scale via {@link CurrencyRounding} ({@code 0..4} fractional digits).</li>
     * </ul>
     */
    public static int resolveNewScheduleAmountScale(String currencyCode, String roundingPolicyVersion) {
        String version = normalizeRoundingPolicyVersion(roundingPolicyVersion);
        int isoDigits = resolveIsoMinorUnits(currencyCode);
        if (ROUNDING_POLICY_V1.equals(version)) {
            if (isoDigits != AMOUNT_SCALE) {
                throw invalidSchedule("New schedule for currency " + currencyCode + " (minor units=" + isoDigits
                        + ") is not supported under roundingPolicyVersion 'v1'; use 'v2' for ISO 4217 minor-unit rounding");
            }
            return AMOUNT_SCALE;
        }
        return isoDigits;
    }

    /**
     * Resolves the authoritative monetary scale for **evaluating / replaying** a schedule snapshot under
     * {@code (currencyCode, roundingPolicyVersion)}.
     *
     * <p>Existing pre-V27 schedules persisted under V20 ({@code currency_code ~ '^[A-Z]{3}$'}) default to
     * {@code v1} after V27 and MUST continue to replay byte-for-byte with signed scale-2 {@code HALF_UP}
     * rounding (including legacy {@code JPY}/{@code KWD} schedules). Schedules pinned to {@code v2} require
     * a valid ISO 4217 currency with {@code 0..4} minor units via {@link CurrencyRounding}.</p>
     */
    public static int resolveAmountScale(String currencyCode, String roundingPolicyVersion) {
        String version = normalizeRoundingPolicyVersion(roundingPolicyVersion);
        if (currencyCode == null || !currencyCode.trim().matches("^[A-Z]{3}$")) {
            throw invalidSchedule("currencyCode must be three upper-case letters, got: " + currencyCode);
        }
        if (ROUNDING_POLICY_V1.equals(version)) {
            return AMOUNT_SCALE;
        }
        return resolveIsoMinorUnits(currencyCode);
    }

    private static int resolveIsoMinorUnits(String currencyCode) {
        int isoDigits;
        try {
            isoDigits = CurrencyRounding.fractionDigitsOf(currencyCode);
        } catch (IllegalArgumentException ex) {
            throw invalidSchedule("Unsupported currencyCode for rate tier schedule: " + ex.getMessage());
        }
        if (isoDigits < 0 || isoDigits > MAX_SUPPORTED_AMOUNT_SCALE) {
            throw invalidSchedule("Currency " + currencyCode + " minor units (" + isoDigits
                    + ") exceed supported rate-tier scale 0.." + MAX_SUPPORTED_AMOUNT_SCALE);
        }
        return isoDigits;
    }

    /** Immutable pure input representing one tier bracket. */
    public record TierSpec(
            int tierOrder,
            BigDecimal lowerBound,
            BigDecimal upperBound,
            BigDecimal unitRate,
            BigDecimal flatFee) {
    }

    /**
     * Validates a tier definition list and returns a normalized, ascending-order copy.
     *
     * @throws BusinessException HTTP 400 {@value #INVALID_SCHEDULE_CODE} on any invalid boundary, gap, overlap,
     *                           duplicate order, or negative rate/fee.
     */
    public static List<TierSpec> validateAndNormalizeTiers(List<TierSpec> rawTiers) {
        return validateAndNormalizeTiers(rawTiers, AMOUNT_SCALE);
    }

    /**
     * Validates a tier definition list and returns a normalized, ascending-order copy with {@code flatFee}
     * normalized to {@code amountScale}.
     */
    public static List<TierSpec> validateAndNormalizeTiers(List<TierSpec> rawTiers, int amountScale) {
        if (amountScale < 0 || amountScale > MAX_SUPPORTED_AMOUNT_SCALE) {
            throw invalidSchedule("Unsupported amount scale: " + amountScale);
        }
        if (rawTiers == null || rawTiers.isEmpty()) {
            throw invalidSchedule("Rate tier schedule must define at least one tier");
        }
        Set<Integer> seenOrders = new HashSet<>();
        for (TierSpec tier : rawTiers) {
            if (tier == null) {
                throw invalidSchedule("Rate tier entry must not be null");
            }
            if (tier.tierOrder() < 1) {
                throw invalidSchedule("tierOrder must be >= 1, got " + tier.tierOrder());
            }
            if (!seenOrders.add(tier.tierOrder())) {
                throw invalidSchedule("Duplicate tierOrder: " + tier.tierOrder());
            }
            if (tier.lowerBound() == null || tier.lowerBound().compareTo(BigDecimal.ZERO) < 0) {
                throw invalidSchedule("lowerBound must be non-negative for tier " + tier.tierOrder());
            }
            if (tier.upperBound() != null && tier.upperBound().compareTo(tier.lowerBound()) <= 0) {
                throw invalidSchedule("upperBound must be strictly greater than lowerBound for tier "
                        + tier.tierOrder());
            }
            if (tier.unitRate() == null || tier.unitRate().compareTo(BigDecimal.ZERO) < 0) {
                throw invalidSchedule("unitRate must be non-negative for tier " + tier.tierOrder());
            }
            BigDecimal fee = tier.flatFee() == null ? BigDecimal.ZERO : tier.flatFee();
            if (fee.compareTo(BigDecimal.ZERO) < 0) {
                throw invalidSchedule("flatFee must be non-negative for tier " + tier.tierOrder());
            }
        }

        List<TierSpec> sorted = rawTiers.stream()
                .sorted(Comparator.comparingInt((TierSpec tierSpec) -> tierSpec.tierOrder()))
                .map(t -> new TierSpec(
                        t.tierOrder(),
                        t.lowerBound().setScale(QUANTITY_SCALE, ROUNDING),
                        t.upperBound() == null ? null : t.upperBound().setScale(QUANTITY_SCALE, ROUNDING),
                        t.unitRate().setScale(UNIT_RATE_SCALE, ROUNDING),
                        (t.flatFee() == null ? BigDecimal.ZERO : t.flatFee()).setScale(amountScale, ROUNDING)))
                .toList();

        if (sorted.getFirst().lowerBound().compareTo(BigDecimal.ZERO) != 0) {
            throw invalidSchedule("First tier must start at lowerBound 0, got "
                    + sorted.getFirst().lowerBound().stripTrailingZeros().toPlainString());
        }

        for (int i = 1; i < sorted.size(); i++) {
            TierSpec prev = sorted.get(i - 1);
            TierSpec curr = sorted.get(i);
            if (prev.upperBound() == null) {
                throw invalidSchedule("Only the final tier may have an unbounded (null) upperBound; tier "
                        + prev.tierOrder() + " is followed by tier " + curr.tierOrder());
            }
            if (prev.upperBound().compareTo(curr.lowerBound()) != 0) {
                throw invalidSchedule("Tiers must be contiguous: tier " + prev.tierOrder()
                        + " upperBound (" + prev.upperBound().stripTrailingZeros().toPlainString()
                        + ") != tier " + curr.tierOrder() + " lowerBound ("
                        + curr.lowerBound().stripTrailingZeros().toPlainString() + ")");
            }
        }

        return sorted;
    }

    /**
     * Evaluates an estimated usage quantity against a validated schedule snapshot.
     *
     * @param snapshot          immutable schedule snapshot
     * @param estimatedQuantity non-negative estimated usage volume
     * @param asOfDate          evaluation effective date (included in trace digest)
     * @return deterministic {@link RateTierEvaluationResponse} including {@link PriceElement}s and SHA-256 digest
     */
    public static RateTierEvaluationResponse evaluate(
            ScheduleSnapshot snapshot,
            BigDecimal estimatedQuantity,
            LocalDate asOfDate) {
        if (snapshot == null) {
            throw invalidSchedule("Rate tier schedule snapshot is required");
        }
        if (snapshot.tierModel() == null) {
            throw invalidSchedule("tierModel is required");
        }
        if (estimatedQuantity == null || estimatedQuantity.compareTo(BigDecimal.ZERO) < 0) {
            throw invalidQuantity("estimatedQuantity must be non-negative");
        }

        String roundingPolicyVersion = normalizeRoundingPolicyVersion(snapshot.roundingPolicyVersion());
        int amountScale = resolveAmountScale(snapshot.currencyCode(), roundingPolicyVersion);
        BigDecimal zeroAmount = BigDecimal.ZERO.setScale(amountScale, ROUNDING);

        List<TierSpec> tiers = validateAndNormalizeTiers(snapshot.tiers(), amountScale);
        BigDecimal quantity = estimatedQuantity.setScale(QUANTITY_SCALE, ROUNDING);

        TierSpec topTier = tiers.getLast();
        if (topTier.upperBound() != null && quantity.compareTo(topTier.upperBound()) > 0) {
            throw invalidQuantity("estimatedQuantity (" + quantity.stripTrailingZeros().toPlainString()
                    + ") exceeds maximum schedule upperBound ("
                    + topTier.upperBound().stripTrailingZeros().toPlainString() + ")");
        }

        List<RateTierBreakdownDto> breakdowns = new ArrayList<>();
        List<PriceElement> elements = new ArrayList<>();
        BigDecimal totalAmount = zeroAmount;
        BigDecimal effectiveUnitRate = ZERO_UNIT;

        switch (snapshot.tierModel()) {
            case GRADUATED -> {
                BigDecimal runningTotal = zeroAmount;
                for (TierSpec tier : tiers) {
                    if (quantity.compareTo(tier.lowerBound()) <= 0) {
                        continue;
                    }
                    BigDecimal effectiveUpper = tier.upperBound() == null
                            ? quantity
                            : quantity.min(tier.upperBound());
                    BigDecimal sliceQty = effectiveUpper.subtract(tier.lowerBound()).setScale(QUANTITY_SCALE, ROUNDING);
                    if (sliceQty.compareTo(BigDecimal.ZERO) <= 0) {
                        continue;
                    }
                    BigDecimal tierAmount = roundAmount(
                            sliceQty.multiply(tier.unitRate()).add(tier.flatFee()),
                            snapshot.currencyCode(), roundingPolicyVersion, amountScale);
                    runningTotal = runningTotal.add(tierAmount).setScale(amountScale, ROUNDING);
                    BigDecimal runningUnit = runningUnitRate(runningTotal, quantity);

                    breakdowns.add(new RateTierBreakdownDto(
                            tier.tierOrder(),
                            tier.lowerBound(),
                            tier.upperBound(),
                            sliceQty,
                            tier.unitRate(),
                            tier.flatFee(),
                            tierAmount));

                    WaterfallStepType stepType = elements.isEmpty()
                            ? WaterfallStepType.BASE_PRICE
                            : WaterfallStepType.SURCHARGE;
                    elements.add(new PriceElement(
                            ProcedureStageType.TIER_VOLUME,
                            stepType,
                            formatDescription(RateTierModel.GRADUATED, tier, sliceQty, tier.unitRate(), tier.flatFee(), tierAmount),
                            tierAmount,
                            runningUnit,
                            ruleId(snapshot.scheduleUuid(), tier.tierOrder()),
                            "GRADUATED_TIER_" + tier.tierOrder()));
                }
                totalAmount = runningTotal;
                effectiveUnitRate = runningUnitRate(totalAmount, quantity);
                if (elements.isEmpty()) {
                    elements.add(new PriceElement(
                            ProcedureStageType.TIER_VOLUME,
                            WaterfallStepType.BASE_PRICE,
                            "GRADUATED usage rating: 0 units = " + zeroAmount.toPlainString(),
                            zeroAmount,
                            ZERO_UNIT,
                            ruleId(snapshot.scheduleUuid(), 0),
                            "GRADUATED_ZERO_USAGE"));
                }
            }
            case VOLUME -> {
                TierSpec matched = findMatchingBracket(tiers, quantity);
                BigDecimal tierAmount = roundAmount(
                        quantity.multiply(matched.unitRate()).add(matched.flatFee()),
                        snapshot.currencyCode(), roundingPolicyVersion, amountScale);
                totalAmount = tierAmount;
                effectiveUnitRate = runningUnitRate(totalAmount, quantity);

                breakdowns.add(new RateTierBreakdownDto(
                        matched.tierOrder(),
                        matched.lowerBound(),
                        matched.upperBound(),
                        quantity,
                        matched.unitRate(),
                        matched.flatFee(),
                        tierAmount));
                elements.add(new PriceElement(
                        ProcedureStageType.TIER_VOLUME,
                        WaterfallStepType.BASE_PRICE,
                        formatDescription(RateTierModel.VOLUME, matched, quantity, matched.unitRate(), matched.flatFee(), tierAmount),
                        tierAmount,
                        effectiveUnitRate,
                        ruleId(snapshot.scheduleUuid(), matched.tierOrder()),
                        "VOLUME_TIER_" + matched.tierOrder()));
            }
            case STAIRSTEP -> {
                TierSpec matched = findMatchingBracket(tiers, quantity);
                BigDecimal tierAmount = roundAmount(
                        matched.flatFee(), snapshot.currencyCode(), roundingPolicyVersion, amountScale);
                totalAmount = tierAmount;
                effectiveUnitRate = runningUnitRate(totalAmount, quantity);

                breakdowns.add(new RateTierBreakdownDto(
                        matched.tierOrder(),
                        matched.lowerBound(),
                        matched.upperBound(),
                        quantity,
                        ZERO_UNIT,
                        matched.flatFee(),
                        tierAmount));
                elements.add(new PriceElement(
                        ProcedureStageType.TIER_VOLUME,
                        WaterfallStepType.BASE_PRICE,
                        formatDescription(RateTierModel.STAIRSTEP, matched, quantity, ZERO_UNIT, matched.flatFee(), tierAmount),
                        tierAmount,
                        effectiveUnitRate,
                        ruleId(snapshot.scheduleUuid(), matched.tierOrder()),
                        "STAIRSTEP_TIER_" + matched.tierOrder()));
            }
        }

        List<PriceElement> immutableElements = List.copyOf(elements);
        List<RateTierBreakdownDto> immutableBreakdowns = List.copyOf(breakdowns);
        String traceDigest = computeTraceDigest(
                snapshot, roundingPolicyVersion, tiers, quantity, asOfDate, totalAmount, effectiveUnitRate, immutableBreakdowns);

        return new RateTierEvaluationResponse(
                snapshot.scheduleUuid(),
                snapshot.scheduleVersion(),
                snapshot.tenantId(),
                snapshot.productExternalId(),
                snapshot.metricCode(),
                snapshot.currencyCode(),
                snapshot.tierModel(),
                snapshot.unitOfMeasure(),
                asOfDate,
                quantity,
                totalAmount,
                effectiveUnitRate,
                immutableElements,
                immutableBreakdowns,
                traceDigest,
                roundingPolicyVersion);
    }

    private static BigDecimal roundAmount(
            BigDecimal raw, String currencyCode, String roundingPolicyVersion, int amountScale) {
        if (ROUNDING_POLICY_V2.equals(roundingPolicyVersion)) {
            return CurrencyRounding.round(raw, currencyCode, ROUNDING);
        }
        return raw.setScale(amountScale, ROUNDING);
    }

    private static TierSpec findMatchingBracket(List<TierSpec> tiers, BigDecimal quantity) {
        for (int i = 0; i < tiers.size(); i++) {
            TierSpec tier = tiers.get(i);
            boolean aboveLower = (i == 0)
                    ? quantity.compareTo(tier.lowerBound()) >= 0
                    : quantity.compareTo(tier.lowerBound()) > 0;
            boolean withinUpper = tier.upperBound() == null || quantity.compareTo(tier.upperBound()) <= 0;
            if (aboveLower && withinUpper) {
                return tier;
            }
        }
        throw invalidQuantity("No matching rate tier for estimatedQuantity "
                + quantity.stripTrailingZeros().toPlainString());
    }

    private static BigDecimal runningUnitRate(BigDecimal totalAmount, BigDecimal quantity) {
        if (quantity.compareTo(BigDecimal.ZERO) == 0) {
            return ZERO_UNIT;
        }
        return totalAmount.divide(quantity, UNIT_RATE_SCALE, ROUNDING);
    }

    private static String ruleId(String scheduleUuid, int tierOrder) {
        String prefix = scheduleUuid == null || scheduleUuid.isBlank() ? "schedule" : scheduleUuid;
        return prefix + ":T" + tierOrder;
    }

    private static String formatDescription(
            RateTierModel model,
            TierSpec tier,
            BigDecimal qty,
            BigDecimal unitRate,
            BigDecimal flatFee,
            BigDecimal amount) {
        String upper = tier.upperBound() == null ? "INF" : tier.upperBound().stripTrailingZeros().toPlainString();
        String lower = tier.lowerBound().stripTrailingZeros().toPlainString();
        if (model == RateTierModel.STAIRSTEP) {
            return String.format("STAIRSTEP tier %d [%s..%s]: flat %s for %s units = %s",
                    tier.tierOrder(), lower, upper, flatFee.toPlainString(),
                    qty.stripTrailingZeros().toPlainString(), amount.toPlainString());
        }
        return String.format("%s tier %d [%s..%s]: %s x %s + %s = %s",
                model.name(), tier.tierOrder(), lower, upper,
                qty.stripTrailingZeros().toPlainString(), unitRate.toPlainString(),
                flatFee.toPlainString(), amount.toPlainString());
    }

    private static String computeTraceDigest(
            ScheduleSnapshot snapshot,
            String roundingPolicyVersion,
            List<TierSpec> tiers,
            BigDecimal quantity,
            LocalDate asOfDate,
            BigDecimal totalAmount,
            BigDecimal effectiveUnitRate,
            List<RateTierBreakdownDto> breakdowns) {
        StringBuilder canonical = new StringBuilder(512);
        canonical.append(roundingPolicyVersion).append('|')
                .append(nullSafe(snapshot.scheduleUuid())).append('|')
                .append(snapshot.scheduleVersion()).append('|')
                .append(nullSafe(snapshot.tenantId())).append('|')
                .append(nullSafe(snapshot.productExternalId())).append('|')
                .append(nullSafe(snapshot.metricCode())).append('|')
                .append(nullSafe(snapshot.currencyCode())).append('|')
                .append(snapshot.tierModel().name()).append('|')
                .append(nullSafe(snapshot.unitOfMeasure())).append('|')
                .append(snapshot.validFrom() == null ? "" : snapshot.validFrom().toString()).append('|')
                .append(snapshot.validTo() == null ? "INF" : snapshot.validTo().toString()).append('|')
                .append(asOfDate == null ? "" : asOfDate.toString()).append('|')
                .append(quantity.toPlainString()).append('|')
                .append(totalAmount.toPlainString()).append('|')
                .append(effectiveUnitRate.toPlainString());

        canonical.append("|TIERS:");
        for (TierSpec tier : tiers) {
            canonical.append('[')
                    .append(tier.tierOrder()).append(',')
                    .append(tier.lowerBound().toPlainString()).append(',')
                    .append(tier.upperBound() == null ? "INF" : tier.upperBound().toPlainString()).append(',')
                    .append(tier.unitRate().toPlainString()).append(',')
                    .append(tier.flatFee().toPlainString())
                    .append(']');
        }

        canonical.append("|BREAKDOWN:");
        for (RateTierBreakdownDto b : breakdowns) {
            canonical.append('[')
                    .append(b.tierOrder()).append(',')
                    .append(b.quantityInTier().toPlainString()).append(',')
                    .append(b.unitRate().toPlainString()).append(',')
                    .append(b.flatFee().toPlainString()).append(',')
                    .append(b.tierAmount().toPlainString())
                    .append(']');
        }

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable", ex);
        }
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private static BusinessException invalidSchedule(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, INVALID_SCHEDULE_CODE);
    }

    private static BusinessException invalidQuantity(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, INVALID_QUANTITY_CODE);
    }
}
