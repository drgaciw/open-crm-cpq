package com.opencrm.pricing.renewal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Prices one flat renewal period for {@link RenewalUpliftBasis#CONTRACTED_NET},
 * {@link RenewalUpliftBasis#CURRENT_LIST}, and {@link RenewalUpliftBasis#LIST_LESS_CONTRACTED_DISCOUNT}
 * across {@link RenewalUpliftMode#UPLIFT_PCT}, {@link RenewalUpliftMode#SAME}, and
 * {@link RenewalUpliftMode#START_FROM_SCRATCH}, using the uplift ADR (D-01 through D-05).
 *
 * <p>Callers pass the five rungs unmerged. This class does not read another service's database,
 * does not call the rules port, does not persist a snapshot, and does not write an event.
 * {@code SAME} carries the request exit net and does not guess a missing one. {@code START_FROM_SCRATCH}
 * returns a distinct unpriced resolution. Other modes stay unpriced.
 * Escalator years are not expanded (DRG-533, DRG-568).
 */
public final class RenewalUpliftResolver {
    public static final String RULES_EXPLANATION_CODE = "RENEWAL_UPLIFT_POLICY";

    private static final int UNIT_SCALE = 4;
    private static final int AMOUNT_SCALE = 2;
    private static final List<RenewalUpliftRungKind> PRECEDENCE = List.of(
            RenewalUpliftRungKind.CLAUSE,
            RenewalUpliftRungKind.LINE,
            RenewalUpliftRungKind.AGREEMENT,
            RenewalUpliftRungKind.ACCOUNT,
            RenewalUpliftRungKind.RULES);

    public RenewalUpliftResult resolve(RenewalUpliftRequest request) {
        return resolve(request, null);
    }

    public RenewalUpliftResult resolve(RenewalUpliftRequest request, PriceBookAsOfClient priceBookAsOfClient) {
        if (request == null) {
            throw new IllegalArgumentException("Renewal uplift request is required");
        }
        if (request.currency() == null || request.currency().isBlank()) {
            throw new IllegalArgumentException("Currency is required");
        }
        if (request.quantity() == null) {
            throw new IllegalArgumentException("Quantity is required");
        }
        if (request.termMonths() == null) {
            throw new IllegalArgumentException("Term months are required");
        }
        if (request.quantity().signum() < 0) {
            throw new IllegalArgumentException("Quantity cannot be negative");
        }
        if (request.termMonths() < 1) {
            throw new IllegalArgumentException("Term months must be at least 1");
        }

        LocalDate effectiveDate = evaluationDate(request);
        boolean missingDate = effectiveDate == null && request.rungs() != null
                && request.rungs().stream().anyMatch(rung -> rung != null && (rung.effectiveFrom() != null
                        || rung.effectiveTo() != null || rung.priceLockUntil() != null));
        // Undated evaluation must not accidentally merge expired, future or overlapping clauses.
        Map<RenewalUpliftRungKind, RenewalUpliftRung> rungs = missingDate ? Map.of() : index(request.rungs(), effectiveDate);
        FieldSource<RenewalUpliftMode> mode = findFirst(rungs, rung -> rung.mode(), false);
        if (mode != null) {
            if (mode.value() != RenewalUpliftMode.UPLIFT_PCT
                    && mode.value() != RenewalUpliftMode.SAME
                    && mode.value() != RenewalUpliftMode.START_FROM_SCRATCH) {
                throw new RenewalUpliftModeOutOfSliceException(mode.value());
            }
            requiredSourceId(rungs.get(mode.rung()));
        }
        FieldSource<RenewalUpliftBasis> basis = first(rungs, renewalUpliftRung -> renewalUpliftRung.basis(), false);
        FieldSource<BigDecimal> percent = first(rungs, renewalUpliftRung -> renewalUpliftRung.upliftPercentPoints(), true);
        FieldSource<BigDecimal> maxIncrease = first(rungs, renewalUpliftRung -> renewalUpliftRung.maxIncreasePct(), false);
        FieldSource<Boolean> notAboveList = first(rungs, renewalUpliftRung -> renewalUpliftRung.notAboveList(), false);
        FieldSource<Boolean> notBelow = first(rungs, renewalUpliftRung -> renewalUpliftRung.notBelowExitNet(), false);
        FieldSource<BigDecimal> minIncrease = first(rungs, renewalUpliftRung -> renewalUpliftRung.minIncreasePct(), false);
        FieldSource<BigDecimal> minUnit = first(rungs, renewalUpliftRung -> renewalUpliftRung.minUnitAmount(), false);
        FieldSource<RenewalPriceAsOf> priceAsOf = first(rungs, renewalUpliftRung -> renewalUpliftRung.priceAsOf(), false);
        FieldSource<BigDecimal> overrideUnitAmount = winningOverride(rungs, mode, percent);
        FieldSource<LocalDate> priceLockUntil = first(rungs, renewalUpliftRung -> renewalUpliftRung.priceLockUntil(), false);

        boolean startFromScratchMode = mode != null && mode.value() == RenewalUpliftMode.START_FROM_SCRATCH;
        boolean priceLocked = priceLockUntil != null
                && effectiveDate != null
                && !effectiveDate.isAfter(priceLockUntil.value());
        boolean alreadyApplied = Boolean.TRUE.equals(request.upliftAlreadyApplied());
        FieldSource<RenewalUpliftBasis> defaultBasis = startFromScratchMode
                ? def(RenewalUpliftBasis.CURRENT_LIST)
                : def(RenewalUpliftBasis.CONTRACTED_NET);

        Merged merged = new Merged(
                request,
                mode,
                basis == null ? defaultBasis : basis,
                percent,
                maxIncrease,
                notAboveList == null ? def(Boolean.FALSE) : notAboveList,
                notBelow == null ? def(Boolean.TRUE) : notBelow,
                minIncrease,
                minUnit,
                priceAsOf == null ? def(RenewalPriceAsOf.EFFECTIVE_DATE) : priceAsOf,
                overrideUnitAmount,
                priceLockUntil,
                priceLocked,
                alreadyApplied,
                clauseId(mode, basis, percent, maxIncrease, notAboveList, notBelow, minIncrease, minUnit,
                        priceAsOf, overrideUnitAmount, priceLockUntil),
                retention(rungs));
        Pin pin = selectPin(merged.priceAsOf().value(), request.pins());

        // A window cannot switch the fallback pin to a date on which that window is no longer valid.
        boolean conflictingPin = effectiveDate != null && request.effectiveOn() == null
                && request.pins().effectiveDate() == null && !effectiveDate.equals(pin.date());
        if (missingDate || conflictingPin) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null);
        }
        if (mode == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE, null, null, null, null, null);
        }
        if (startFromScratchMode) {
            return finish(merged, pin, RenewalUpliftResolution.START_FROM_SCRATCH,
                    null, null, null, null, null, null);
        }
        if (overrideUnitAmount != null && overrideUnitAmount.value().signum() < 0) {
            throw new IllegalArgumentException("Renewal override unit amount cannot be negative");
        }
        if (mode.value() == RenewalUpliftMode.SAME) {
            return resolveSame(merged, pin);
        }
        if (percent == null && overrideUnitAmount == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_UPLIFT, null, null, null, null, null);
        }
        if (percent != null && (percent.value().signum() < 0 || percent.value().compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new IllegalArgumentException("Renewal uplift percent points must be between 0 and 100");
        }
        if (merged.basis().value() == RenewalUpliftBasis.CURRENT_LIST) {
            return resolveCurrentList(merged, pin, priceBookAsOfClient);
        }
        if (merged.basis().value() == RenewalUpliftBasis.LIST_LESS_CONTRACTED_DISCOUNT) {
            return resolveListLessContractedDiscount(merged, pin, priceBookAsOfClient);
        }
        if (merged.basis().value() != RenewalUpliftBasis.CONTRACTED_NET
                || request.exitNet() == null
                || request.exitNet().signum() < 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null);
        }
        boolean listRequired = Boolean.TRUE.equals(merged.notAboveList().value());
        if (pin.date() == null || pin.versionId() == null
                || (listRequired && (pin.listUnit() == null || pin.listUnit().signum() < 0))) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null);
        }

        return applyBoundsAndPrice(merged, pin, request.exitNet(), listRequired ? pin.listUnit() : null);
    }

    private static LocalDate evaluationDate(RenewalUpliftRequest request) {
        if (request.effectiveOn() != null) return request.effectiveOn();
        if (request.pins() == null) return null;
        if (request.pins().effectiveDate() != null) return request.pins().effectiveDate();
        if (request.rungs() == null) return null;
        // A selected action or line-start date can supply the window clock when the effective pin is absent.
        for (var kind : PRECEDENCE) {
            if (kind == RenewalUpliftRungKind.RULES) continue;
            for (var rung : request.rungs()) {
                if (rung == null || rung.kind() != kind || rung.priceAsOf() == null) continue;
                LocalDate date = selectPin(rung.priceAsOf(), request.pins()).date();
                if (date == null || activeOn(rung, date)) return date;
            }
        }
        return null;
    }

    private static FieldSource<BigDecimal> winningOverride(
            Map<RenewalUpliftRungKind, RenewalUpliftRung> rungs,
            FieldSource<RenewalUpliftMode> mode,
            FieldSource<BigDecimal> percent) {
        var amount = findFirst(rungs, RenewalUpliftRung::overrideUnitAmount, false);
        if (amount == null || mode == null || mode.value() == RenewalUpliftMode.START_FROM_SCRATCH) return null;
        int rank = PRECEDENCE.indexOf(amount.rung());
        int modeRank = PRECEDENCE.indexOf(mode.rung());
        if (rank > modeRank || (mode.value() == RenewalUpliftMode.SAME && rank == modeRank)
                || (percent != null && rank > PRECEDENCE.indexOf(percent.rung()))) {
            return null;
        }
        requiredSourceId(rungs.get(amount.rung()));
        return amount;
    }

    private static RenewalUpliftResult resolveCurrentList(
            Merged merged,
            Pin pin,
            PriceBookAsOfClient priceBookAsOfClient) {
        RenewalUpliftRequest request = merged.request();
        if (pin.date() == null || priceBookAsOfClient == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        if (request.priceBookId() != null && request.priceBookId() <= 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        if (request.exitNet() != null && request.exitNet().signum() < 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        boolean exitNetRequiredForBounds = merged.maxIncreasePct() != null
                || merged.minIncreasePct() != null
                || Boolean.TRUE.equals(merged.notBelowExitNet().value())
                || merged.priceLocked()
                || merged.upliftAlreadyApplied();
        if (exitNetRequiredForBounds && request.exitNet() == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        Pin effectivePin = resolveAsOfPin(request, pin, priceBookAsOfClient);
        if (effectivePin == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }

        BigDecimal baseAmount = effectivePin.listUnit();
        boolean listRequired = Boolean.TRUE.equals(merged.notAboveList().value());
        // ADR D-02: maxIncreasePct, minIncreasePct, and notBelowExitNet always bind to exitNet,
        // including when the renewal basis is CURRENT_LIST.
        return applyBoundsAndPrice(merged, effectivePin, baseAmount, listRequired ? effectivePin.listUnit() : null);
    }

    private static RenewalUpliftResult resolveListLessContractedDiscount(
            Merged merged,
            Pin pin,
            PriceBookAsOfClient priceBookAsOfClient) {
        RenewalUpliftRequest request = merged.request();
        if (request.priorListUnit() == null
                || request.priorListUnit().signum() <= 0
                || request.exitNet() == null
                || request.exitNet().signum() < 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        if (pin.date() == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        if (request.priceBookId() != null && request.priceBookId() <= 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }
        Pin effectivePin = resolveAsOfPin(request, pin, priceBookAsOfClient);
        if (effectivePin == null) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null, null);
        }

        BigDecimal discountRatio = request.exitNet().divide(request.priorListUnit(), MathContext.DECIMAL128);
        BigDecimal rawDiscount = BigDecimal.ONE.subtract(discountRatio, MathContext.DECIMAL128);
        BigDecimal effectiveDiscount = rawDiscount.signum() < 0 ? BigDecimal.ZERO : rawDiscount;
        BigDecimal retainedFactor = BigDecimal.ONE.subtract(effectiveDiscount, MathContext.DECIMAL128);
        BigDecimal baseAmount = effectivePin.listUnit().multiply(retainedFactor, MathContext.DECIMAL128);
        boolean listRequired = Boolean.TRUE.equals(merged.notAboveList().value());
        return applyBoundsAndPrice(merged, effectivePin, baseAmount, listRequired ? effectivePin.listUnit() : null);
    }

    private static Pin resolveAsOfPin(
            RenewalUpliftRequest request,
            Pin pin,
            PriceBookAsOfClient priceBookAsOfClient) {
        String sku = blankToNull(request.productExternalId());
        String requestedRegion = blankToNull(request.region());
        if (sku != null) {
            if (priceBookAsOfClient == null) {
                return null;
            }
            Optional<PriceBookAsOfClient.ResolvedAsOfPrice> resolved;
            try {
                resolved = priceBookAsOfClient.resolveAsOf(new PriceBookAsOfClient.PriceBookAsOfQuery(
                        pin.date(),
                        sku,
                        request.currency(),
                        requestedRegion,
                        blankToNull(request.unitOfMeasure()),
                        request.priceBookId()));
            } catch (RuntimeException ex) {
                resolved = Optional.empty();
            }
            if (resolved == null || resolved.isEmpty()) {
                return null;
            }
            PriceBookAsOfClient.ResolvedAsOfPrice asOf = resolved.get();
            String versionId = blankToNull(asOf.versionId());
            if (asOf.listUnit() == null || asOf.listUnit().signum() < 0 || versionId == null) {
                return null;
            }
            if (!matchesResolvedPriceBookConstraints(asOf, request.currency(), requestedRegion,
                    request.priceBookId(), pin.date())) {
                return null;
            }
            return new Pin(
                    asOf.effectiveDate() != null ? asOf.effectiveDate() : pin.date(),
                    versionId,
                    asOf.listUnit());
        }
        if (pin.versionId() == null || pin.listUnit() == null || pin.listUnit().signum() < 0) {
            return null;
        }
        return pin;
    }

    private static RenewalUpliftResult applyBoundsAndPrice(
            Merged merged,
            Pin effectivePin,
            BigDecimal basisAmount,
            BigDecimal listForCap) {
        RenewalUpliftRequest request = merged.request();
        boolean held = merged.priceLocked() || merged.upliftAlreadyApplied();
        Side cap = cap(request.exitNet(), merged.maxIncreasePct(), listForCap);
        Side floor = floor(request.exitNet(), merged.notBelowExitNet().value(),
                held ? null : merged.minIncreasePct(), merged.minUnitAmount());
        if (cap != null && floor != null && floor.normalized().compareTo(cap.normalized()) > 0) {
            return finish(merged, effectivePin, RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT,
                    bound(cap), bound(floor), null, null, null, basisAmount);
        }

        // Check the actual fixed unit, never a displaced amount. Only a computed uplift may be clamped.
        if (held || merged.overrideUnitAmount() != null || merged.mode().value() == RenewalUpliftMode.SAME) {
            BigDecimal fixed = held || merged.overrideUnitAmount() == null
                    ? request.exitNet() : merged.overrideUnitAmount().value();
            BigDecimal unit = fixed.setScale(UNIT_SCALE, RoundingMode.HALF_UP);
            if ((cap != null && unit.compareTo(cap.normalized()) > 0)
                    || (floor != null && unit.compareTo(floor.normalized()) < 0)) {
                return finish(merged, effectivePin, RenewalUpliftResolution.PRICE_PROTECTION_CONFLICT,
                        bound(cap), bound(floor), null, null, null, basisAmount);
            }
            return finish(merged, effectivePin, RenewalUpliftResolution.PRICED,
                    bound(cap), bound(floor), null, null, unit, basisAmount);
        }

        BigDecimal unit = increase(basisAmount, merged.percentPoints().value()).setScale(UNIT_SCALE, RoundingMode.HALF_UP);
        MonetaryBound capApplied = null;
        MonetaryBound floorApplied = null;
        if (cap != null && unit.compareTo(cap.normalized()) > 0) {
            unit = cap.normalized();
            capApplied = bound(cap);
        }
        if (floor != null && unit.compareTo(floor.normalized()) < 0) {
            unit = floor.normalized();
            floorApplied = bound(floor);
        }
        if (unit.signum() < 0) {
            throw new IllegalArgumentException("Renewal unit price cannot be negative");
        }
        return finish(merged, effectivePin, RenewalUpliftResolution.PRICED,
                bound(cap), bound(floor), capApplied, floorApplied, unit, basisAmount);
    }

    /**
     * SAME carries the request exit net at scale 4. Percent and basis are ignored.
     * A missing or negative exit net is unresolved. The unit is not clamped: a value outside a
     * normalized cap or floor is a price-protection conflict.
     */
    private static RenewalUpliftResult resolveSame(Merged merged, Pin pin) {
        RenewalUpliftRequest request = merged.request();
        if (request.exitNet() == null || request.exitNet().signum() < 0) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null);
        }
        boolean listRequired = Boolean.TRUE.equals(merged.notAboveList().value());
        if (pin.date() == null || pin.versionId() == null
                || (listRequired && (pin.listUnit() == null || pin.listUnit().signum() < 0))) {
            return finish(merged, pin, RenewalUpliftResolution.UNRESOLVED_BASIS, null, null, null, null, null);
        }
        BigDecimal basisAmount = merged.basis().value() == RenewalUpliftBasis.CONTRACTED_NET ? request.exitNet() : null;
        return applyBoundsAndPrice(merged, pin, basisAmount, listRequired ? pin.listUnit() : null);
    }

    private static RenewalUpliftResult finish(
            Merged merged,
            Pin pin,
            RenewalUpliftResolution resolution,
            MonetaryBound capBound,
            MonetaryBound floorBound,
            MonetaryBound capApplied,
            MonetaryBound floorApplied,
            BigDecimal unitPrice) {
        RenewalUpliftRequest request = merged.request();
        BigDecimal basisAmount = null;
        if (merged.basis().value() == RenewalUpliftBasis.CONTRACTED_NET
                && request.exitNet() != null
                && request.exitNet().signum() >= 0) {
            basisAmount = request.exitNet();
        }
        return finish(merged, pin, resolution, capBound, floorBound, capApplied, floorApplied, unitPrice, basisAmount);
    }

    private static RenewalUpliftResult finish(
            Merged merged,
            Pin pin,
            RenewalUpliftResolution resolution,
            MonetaryBound capBound,
            MonetaryBound floorBound,
            MonetaryBound capApplied,
            MonetaryBound floorApplied,
            BigDecimal unitPrice,
            BigDecimal basisAmount) {
        RenewalUpliftRequest request = merged.request();
        boolean same = merged.mode() != null && merged.mode().value() == RenewalUpliftMode.SAME;
        boolean startFromScratch = resolution == RenewalUpliftResolution.START_FROM_SCRATCH;
        boolean rulesSupplied = !same
                && !startFromScratch
                && !merged.priceLocked() && !merged.upliftAlreadyApplied()
                && merged.overrideUnitAmount() == null
                && merged.percentPoints() != null
                && merged.percentPoints().rung() == RenewalUpliftRungKind.RULES
                && resolution != RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE
                && resolution != RenewalUpliftResolution.UNRESOLVED_UPLIFT;
        BigDecimal extended = null;
        Integer periods = null;
        if (unitPrice != null) {
            periods = 1;
            extended = extend(unitPrice, request.quantity(), request.termMonths());
        }
        return new RenewalUpliftResult(
                resolution,
                merged.mode(),
                merged.basis(),
                merged.percentPoints(),
                request.exitNet(),
                basisAmount,
                merged.priceAsOf(),
                pin.date(),
                pin.versionId(),
                pin.listUnit(),
                merged.maxIncreasePct(),
                merged.notAboveList(),
                merged.notBelowExitNet(),
                merged.minIncreasePct(),
                merged.minUnitAmount(),
                capBound,
                floorBound,
                capApplied,
                floorApplied,
                unitPrice,
                extended,
                periods,
                appliedId(merged, resolution),
                merged.clauseId(),
                rulesSupplied,
                rulesSupplied ? RULES_EXPLANATION_CODE : null,
                merged.retentionMarker(),
                request.currency(),
                request.quantity(),
                request.termMonths(),
                merged.overrideUnitAmount(),
                merged.priceLockUntil(),
                merged.priceLocked(),
                merged.upliftAlreadyApplied(),
                startFromScratch);
    }

    private static String appliedId(Merged merged, RenewalUpliftResolution resolution) {
        if (resolution == RenewalUpliftResolution.UNRESOLVED_RENEWAL_MODE || merged.mode() == null) {
            return null;
        }
        if (merged.mode().value() == RenewalUpliftMode.START_FROM_SCRATCH) return merged.mode().sourceId();
        if (merged.priceLocked()) return merged.priceLockUntil().sourceId();
        if (merged.upliftAlreadyApplied()) return merged.mode().sourceId();
        if (merged.overrideUnitAmount() != null) return merged.overrideUnitAmount().sourceId();
        if (merged.mode().value() == RenewalUpliftMode.SAME) {
            return merged.mode().sourceId();
        }
        if (merged.percentPoints() != null && resolution != RenewalUpliftResolution.UNRESOLVED_UPLIFT) {
            return merged.percentPoints().sourceId();
        }
        return merged.mode().sourceId();
    }

    private static boolean matchesResolvedPriceBookConstraints(
            PriceBookAsOfClient.ResolvedAsOfPrice asOf,
            String requestedCurrency,
            String requestedRegion,
            Long requestedPriceBookId,
            LocalDate requestedEffectiveDate) {
        if (asOf.currency() != null && !asOf.currency().trim().equalsIgnoreCase(requestedCurrency.trim())) {
            return false;
        }
        if (requestedRegion != null && asOf.region() != null
                && !asOf.region().trim().equalsIgnoreCase(requestedRegion)) {
            return false;
        }
        if (requestedPriceBookId != null && asOf.priceBookId() != null
                && !requestedPriceBookId.equals(asOf.priceBookId())) {
            return false;
        }
        if (Boolean.FALSE.equals(asOf.active())) {
            return false;
        }
        return asOf.effectiveDate() == null || !asOf.effectiveDate().isAfter(requestedEffectiveDate);
    }

    private static Side cap(BigDecimal exitNet, FieldSource<BigDecimal> maxIncrease, BigDecimal listUnit) {
        Side winner = null;
        if (maxIncrease != null) {
            winner = lower(winner, side(increase(exitNet, maxIncrease.value()), RoundingMode.FLOOR));
        }
        if (listUnit != null) {
            winner = lower(winner, side(listUnit, RoundingMode.FLOOR));
        }
        return winner;
    }

    private static Side floor(BigDecimal exitNet, boolean notBelowExitNet, FieldSource<BigDecimal> minIncrease,
                              FieldSource<BigDecimal> minUnit) {
        Side winner = null;
        if (notBelowExitNet && exitNet != null && exitNet.signum() >= 0) {
            winner = higher(winner, side(exitNet, RoundingMode.CEILING));
        }
        if (minIncrease != null) {
            winner = higher(winner, side(increase(exitNet, minIncrease.value()), RoundingMode.CEILING));
        }
        if (minUnit != null) {
            winner = higher(winner, side(minUnit.value(), RoundingMode.CEILING));
        }
        return winner;
    }

    private static Side lower(Side current, Side candidate) {
        if (current == null || candidate.normalized().compareTo(current.normalized()) < 0
                || (candidate.normalized().compareTo(current.normalized()) == 0
                    && candidate.exact().compareTo(current.exact()) < 0)) {
            return candidate;
        }
        return current;
    }

    private static Side higher(Side current, Side candidate) {
        if (current == null || candidate.normalized().compareTo(current.normalized()) > 0
                || (candidate.normalized().compareTo(current.normalized()) == 0
                    && candidate.exact().compareTo(current.exact()) > 0)) {
            return candidate;
        }
        return current;
    }

    private static Side side(BigDecimal exact, RoundingMode mode) {
        return new Side(exact, exact.setScale(UNIT_SCALE, mode));
    }

    private static MonetaryBound bound(Side side) {
        if (side == null) {
            return null;
        }
        return new MonetaryBound(side.exact(), side.normalized());
    }

    private static BigDecimal increase(BigDecimal base, BigDecimal percentPoints) {
        return base.multiply(BigDecimal.ONE.add(percentPoints.movePointLeft(2)));
    }

    private static BigDecimal extend(BigDecimal unit, BigDecimal quantity, int termMonths) {
        BigDecimal monthly = unit.multiply(quantity).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
        return monthly.multiply(BigDecimal.valueOf(termMonths)).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }

    private static boolean activeOn(RenewalUpliftRung rung, LocalDate date) {
        return (rung.effectiveFrom() == null || !date.isBefore(rung.effectiveFrom()))
                && (rung.effectiveTo() == null || !date.isAfter(rung.effectiveTo()));
    }

    private static Map<RenewalUpliftRungKind, RenewalUpliftRung> index(
            List<RenewalUpliftRung> rungs,
            LocalDate effectiveDate) {
        Map<RenewalUpliftRungKind, RenewalUpliftRung> indexed = new EnumMap<>(RenewalUpliftRungKind.class);
        if (rungs == null) {
            return indexed;
        }
        for (RenewalUpliftRung rung : rungs) {
            if (rung == null || rung.kind() == null) {
                throw new IllegalArgumentException("Each renewal uplift rung needs a kind");
            }
            if (effectiveDate != null && !activeOn(rung, effectiveDate)) {
                continue;
            }
            if (indexed.put(rung.kind(), rung) != null) {
                throw new IllegalArgumentException("Duplicate renewal uplift rung: " + rung.kind());
            }
        }
        return indexed;
    }

    private static <T> FieldSource<T> first(
            Map<RenewalUpliftRungKind, RenewalUpliftRung> rungs,
            FieldReader<T> read,
            boolean allowRules) {
        FieldSource<T> source = findFirst(rungs, read, allowRules);
        if (source != null) {
            requiredSourceId(rungs.get(source.rung()));
        }
        return source;
    }

    private static <T> FieldSource<T> findFirst(
            Map<RenewalUpliftRungKind, RenewalUpliftRung> rungs,
            FieldReader<T> read,
            boolean allowRules) {
        for (RenewalUpliftRungKind kind : PRECEDENCE) {
            if (kind == RenewalUpliftRungKind.RULES && !allowRules) {
                continue;
            }
            RenewalUpliftRung rung = rungs.get(kind);
            if (rung == null) {
                continue;
            }
            T value = read.read(rung);
            if (value != null) {
                return new FieldSource<>(value, kind, blankToNull(rung.sourceId()));
            }
        }
        return null;
    }

    private static String clauseId(FieldSource<?>... sources) {
        for (FieldSource<?> source : sources) {
            if (source != null && source.rung() == RenewalUpliftRungKind.CLAUSE) {
                return source.sourceId();
            }
        }
        return null;
    }

    private static String retention(Map<RenewalUpliftRungKind, RenewalUpliftRung> rungs) {
        RenewalUpliftRung rules = rungs.get(RenewalUpliftRungKind.RULES);
        if (rules == null) {
            return null;
        }
        String marker = blankToNull(rules.retentionMarker());
        if (marker != null) {
            requiredSourceId(rules);
        }
        return marker;
    }

    private static String requiredSourceId(RenewalUpliftRung rung) {
        String sourceId = blankToNull(rung.sourceId());
        if (sourceId == null) {
            throw new IllegalArgumentException("Contributing " + rung.kind() + " rung requires a source ID");
        }
        return sourceId;
    }

    private static Pin selectPin(RenewalPriceAsOf priceAsOf, RenewalPriceAsOfPins pins) {
        if (pins == null) {
            return new Pin(null, null, null);
        }
        return switch (priceAsOf) {
            case ACTION_DATE -> new Pin(pins.actionDate(), blankToNull(pins.actionPriceBookVersionId()), pins.actionListUnit());
            case EFFECTIVE_DATE -> new Pin(
                    pins.effectiveDate(), blankToNull(pins.effectivePriceBookVersionId()), pins.effectiveListUnit());
            case LINE_START -> new Pin(pins.lineStart(), blankToNull(pins.lineStartPriceBookVersionId()), pins.lineStartListUnit());
        };
    }

    private static <T> FieldSource<T> def(T value) {
        return new FieldSource<>(value, null, null);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value;
    }

    @FunctionalInterface
    private interface FieldReader<T> {
        T read(RenewalUpliftRung rung);
    }

    private record Merged(
            RenewalUpliftRequest request,
            FieldSource<RenewalUpliftMode> mode,
            FieldSource<RenewalUpliftBasis> basis,
            FieldSource<BigDecimal> percentPoints,
            FieldSource<BigDecimal> maxIncreasePct,
            FieldSource<Boolean> notAboveList,
            FieldSource<Boolean> notBelowExitNet,
            FieldSource<BigDecimal> minIncreasePct,
            FieldSource<BigDecimal> minUnitAmount,
            FieldSource<RenewalPriceAsOf> priceAsOf,
            FieldSource<BigDecimal> overrideUnitAmount,
            FieldSource<LocalDate> priceLockUntil,
            boolean priceLocked,
            boolean upliftAlreadyApplied,
            String clauseId,
            String retentionMarker) {
    }

    private record Pin(LocalDate date, String versionId, BigDecimal listUnit) {
    }

    private record Side(BigDecimal exact, BigDecimal normalized) {
    }
}
