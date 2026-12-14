package com.opencrm.contract.commitment;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** N4 v1 monetary contract. Pricing and CAM independently replay the same versioned fixtures. */
public final class MinimumSpend {
    private MinimumSpend() {}

    public enum Billing { ARREARS, PREPAID }
    public enum Carry { CARRY, EXPIRE }
    public enum Treatment { PAYMENT, PRICE_REDUCTION }
    public enum Reason { ELIGIBLE, WINDOW, SKU, FEE }
    public enum Rounding { USD_TIER_HALF_UP_V1 }

    /** Inclusive dates. Carry applies to unspent credits, never to the minimum debit. */
    public record Agreement(String id, int version, LocalDate start, LocalDate end, String currency,
                            Rounding rounding, BigDecimal minimum, Billing billing, Carry carry,
                            List<String> eligibleSkus, List<String> excludedFees) {
        public Agreement {
            eligibleSkus = List.copyOf(eligibleSkus);
            excludedFees = List.copyOf(excludedFees);
        }
    }

    /** One source line with local amounts before commitment credits, one amount per tier. */
    public record Charge(String id, String sku, String fee, LocalDate serviceDate, String currency,
                         String scheduleId, int scheduleVersion, List<BigDecimal> tiers) {
        public Charge {
            tiers = List.copyOf(tiers);
        }
    }

    /** A single-use grant in the agreement currency, valid through expiresOn (inclusive). */
    public record Credit(String id, int priority, BigDecimal amount, LocalDate expiresOn, Treatment treatment) {}
    public record Line(Charge charge, BigDecimal amount, Reason reason) {}
    public record Drawdown(Credit credit, BigDecimal used, BigDecimal remaining, boolean expired) {}
    public record Result(List<Line> lines, List<Drawdown> drawdowns, List<Credit> carryForward,
                         BigDecimal eligibleGross, BigDecimal excluded, BigDecimal payment,
                         BigDecimal priceReduction, BigDecimal eligibleBilled, BigDecimal remainingMinimum,
                         BigDecimal due) {}

    static Result calculate(Agreement terms, List<Charge> charges, List<Credit> credits) {
        validate(terms);
        if (charges == null || credits == null) throw invalid("Charges and credits are required");
        var ids = new HashSet<String>();
        var lines = new ArrayList<Line>();
        BigDecimal gross = ZERO;
        BigDecimal excluded = ZERO;
        for (Charge c : charges) {
            if (c == null) throw invalid("Invalid or duplicate charge");
            require(key(c.id()) && ids.add(c.id()) && key(c.sku()) && key(c.fee())
                    && c.serviceDate() != null, "Invalid or duplicate charge");
            require(terms.currency().equals(c.currency()) && key(c.scheduleId()) && c.scheduleVersion() > 0
                    && c.tiers() != null && !c.tiers().isEmpty(), "Local versioned tier evidence required");
            BigDecimal amount = ZERO;
            for (BigDecimal tier : c.tiers()) {
                require(nonNegative(tier), "Invalid tier amount");
                amount = amount.add(tier.setScale(2, RoundingMode.HALF_UP));
            }
            Reason reason = classify(terms, c);
            lines.add(new Line(c, amount, reason));
            if (reason == Reason.ELIGIBLE) gross = gross.add(amount);
            else excluded = excluded.add(amount);
        }
        lines.sort(Comparator.comparing(line -> line.charge().id()));

        ids.clear();
        for (Credit c : credits) {
            require(c != null && key(c.id()) && ids.add(c.id()) && c.expiresOn() != null
                    && c.treatment() != null && c.priority() >= 0 && money(c.amount()),
                    "Invalid or duplicate credit source");
        }
        var draws = new ArrayList<Drawdown>();
        var carry = new ArrayList<Credit>();
        BigDecimal payment = ZERO;
        BigDecimal reduction = ZERO;
        // Both treatments consume the same eligible pool. Only a price reduction changes billed spend.
        for (Credit c : credits.stream().sorted(CREDIT_ORDER).toList()) {
            boolean expired = c.expiresOn().isBefore(terms.end());
            BigDecimal used = expired ? ZERO : c.amount().min(gross.subtract(payment).subtract(reduction)).setScale(2);
            if (c.treatment() == Treatment.PAYMENT) payment = payment.add(used);
            else reduction = reduction.add(used);
            BigDecimal remaining = c.amount().subtract(used);
            draws.add(new Drawdown(c, used, remaining, expired));
            if (terms.carry() == Carry.CARRY && c.expiresOn().isAfter(terms.end()) && remaining.signum() > 0) {
                carry.add(new Credit(c.id(), c.priority(), remaining, c.expiresOn(), c.treatment()));
            }
        }
        BigDecimal billed = gross.subtract(reduction);
        BigDecimal gap = terms.minimum().subtract(billed).max(ZERO).setScale(2);
        return new Result(List.copyOf(lines), List.copyOf(draws), List.copyOf(carry), gross, excluded,
                payment, reduction, billed, gap, terms.billing() == Billing.PREPAID ? ZERO : gap);
    }

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);
    private static final Comparator<Credit> CREDIT_ORDER = Comparator.comparingInt((Credit item) -> item.priority())
            .thenComparing(item -> item.expiresOn()).thenComparing(item -> item.id());

    static void validate(Agreement a) {
        if (a == null) throw invalid("Versioned agreement, minimum, billing, carry and valid service window required");
        require(key(a.id()) && a.version() > 0 && a.start() != null && a.end() != null
                && !a.end().isBefore(a.start()) && a.billing() != null && a.carry() != null && money(a.minimum()),
                "Versioned agreement, minimum, billing, carry and valid service window required");
        require(a.eligibleSkus() != null && !a.eligibleSkus().isEmpty() && a.excludedFees() != null
                && a.eligibleSkus().stream().allMatch(MinimumSpend::key)
                && a.excludedFees().stream().allMatch(MinimumSpend::key), "Invalid SKU or exclusion policy");
        require("USD".equals(a.currency()) && a.rounding() == Rounding.USD_TIER_HALF_UP_V1,
                "Only signed USD per-tier v1 is supported; no implicit FX");
    }

    private static Reason classify(Agreement a, Charge c) {
        if (c.serviceDate().isBefore(a.start()) || c.serviceDate().isAfter(a.end())) return Reason.WINDOW;
        if (a.excludedFees().contains(c.fee())) return Reason.FEE;
        return a.eligibleSkus().contains(c.sku()) ? Reason.ELIGIBLE : Reason.SKU;
    }

    static boolean key(String value) {
        return value != null && !value.isBlank() && value.equals(value.strip()) && value.length() <= 255;
    }

    static boolean nonNegative(BigDecimal amount) {
        return amount != null && amount.signum() >= 0 && amount.scale() >= -18 && amount.scale() <= 18
                && amount.precision() <= 38;
    }

    private static boolean money(BigDecimal value) {
        return nonNegative(value) && value.stripTrailingZeros().scale() <= 2;
    }

    static void require(boolean valid, String message) {
        if (!valid) throw invalid(message);
    }

    static BusinessException invalid(String message) {
        return new BusinessException(message, HttpStatus.BAD_REQUEST, "INVALID_MINIMUM_SPEND");
    }
}
