package com.opencrm.pricing.allocation;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.allocation.DealAllocation.Request;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Capped proportional allocation. Input order is canonical (line ID, period), never display order. */
record CommercialSplit(BigDecimal requested, BigDecimal available, BigDecimal shortfall, List<BigDecimal> discounts) {
    record Weight(BigDecimal extended, BigDecimal billed, BigDecimal capacity) {}
    private record Residual(int index, BigDecimal remainder) {}

    static CommercialSplit calculate(Request request, List<Weight> weights, int scale) {
        BigDecimal zero = BigDecimal.ZERO.setScale(scale);
        BigDecimal total = weights.stream().map(Weight::billed).reduce(zero, BigDecimal::add);
        BigDecimal available = weights.stream().map(Weight::capacity).reduce(zero, BigDecimal::add);
        if ((request.concession() == null) == (request.targetNet() == null)) {
            throw invalid("Supply exactly one concession or target net");
        }
        // Bound the integer part before aligning decimal scales, including for scientific notation.
        BigDecimal input = request.concession() != null ? request.concession() : request.targetNet();
        if (input.signum() < 0 || (long) input.precision() - input.scale() > 38
                || input.stripTrailingZeros().scale() > scale) {
            throw invalid("Expected a nonnegative quote currency amount of at most 38 integer digits");
        }
        input = input.signum() == 0 ? zero : input.setScale(scale);
        BigDecimal amount = request.concession() != null ? input : total.subtract(input);
        if (amount.signum() <= 0) {
            throw invalid("Expected a positive reduction in quote currency minor units");
        }
        BigDecimal shortfall = amount.subtract(available).max(zero);
        var discounts = new ArrayList<>(Collections.nCopies(weights.size(), zero));
        if (shortfall.signum() == 0) distribute(weights, discounts, amount);
        return new CommercialSplit(amount, available, shortfall, List.copyOf(discounts));
    }

    private static void distribute(List<Weight> weights, List<BigDecimal> payouts, BigDecimal remaining) {
        var active = new ArrayList<Integer>();
        for (int i = 0; i < weights.size(); i++) {
            if (weights.get(i).capacity().signum() > 0) active.add(i);
        }
        int scale = remaining.scale();
        while (remaining.signum() > 0) {
            BigDecimal sum = active.stream().map(i -> weights.get(i).extended()).reduce(BigDecimal.ZERO, BigDecimal::add);
            // Fix saturated lines first, then recompute the proportions over the remaining eligible net.
            BigDecimal budget = remaining;
            var capped = active.stream().filter(i -> budget.multiply(weights.get(i).extended())
                    .compareTo(sum.multiply(weights.get(i).capacity())) >= 0).toList();
            if (!capped.isEmpty()) {
                for (int i : capped) {
                    payouts.set(i, weights.get(i).capacity());
                    remaining = remaining.subtract(payouts.get(i));
                }
                active.removeAll(new HashSet<>(capped));
                continue;
            }

            var residuals = new ArrayList<Residual>();
            for (int i : active) {
                BigDecimal numerator = budget.multiply(weights.get(i).extended());
                BigDecimal share = numerator.divide(sum, scale, RoundingMode.DOWN);
                payouts.set(i, share);
                remaining = remaining.subtract(share);
                // Common denominator: compare exact numerators without rounding a fractional rate.
                residuals.add(new Residual(i, numerator.subtract(share.multiply(sum))));
            }
            residuals.sort(Comparator.comparing(Residual::remainder).reversed().thenComparingInt(Residual::index));
            int extra = remaining.movePointRight(scale).intValueExact();
            for (int n = 0; n < extra; n++) {
                int i = residuals.get(n).index();
                payouts.set(i, payouts.get(i).add(remaining.ulp()));
            }
            return;
        }
    }

    static BusinessException invalid(String message) {
        return new BusinessException(message, HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_DEAL_ALLOCATION");
    }
}
