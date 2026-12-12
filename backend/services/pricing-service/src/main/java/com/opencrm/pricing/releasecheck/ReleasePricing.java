package com.opencrm.pricing.releasecheck;

import com.opencrm.common.exception.BusinessException;
import com.opencrm.pricing.ratetier.RateTierEvaluator;
import com.opencrm.pricing.ratetier.RateTierEvaluator.ScheduleSnapshot;
import com.opencrm.pricing.releasecheck.ReleasePlan.*;
import com.opencrm.pricing.releasecheck.ReleaseReport.Margin;
import com.opencrm.pricing.releasecheck.ReleaseReport.Price;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;

import static java.math.RoundingMode.HALF_UP;

/** Deterministic evaluator for recorded artifacts only. Never evaluates customer-supplied rule code. */
final class ReleasePricing {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    static void require(boolean condition, String code) {
        if (!condition) throw new BusinessException("Invalid release evidence", code);
    }

    static boolean named(String text) {
        return text != null && !text.isBlank();
    }

    private static boolean positive(BigDecimal amount) {
        return amount != null && amount.signum() > 0;
    }

    private static boolean percentage(BigDecimal amount) {
        return amount != null && amount.signum() >= 0 && amount.compareTo(HUNDRED) <= 0;
    }

    private static BigDecimal reduction(BigDecimal original, BigDecimal net) {
        return positive(original) ? original.subtract(net).movePointRight(2).divide(original, 6, HALF_UP) : null;
    }

    static Price price(String tenant, Line line, Terms terms, LocalDate date, BigDecimal usage, boolean promotions) {
        require(terms != null && named(terms.procedure()) && named(terms.rulesVersion()) && terms.rules() != null,
                "INCOMPLETE_EVIDENCE");
        int scale = switch (line.currency()) {
            case "JPY" -> 0;
            case "KWD" -> 3;
            case "USD", "EUR" -> 2;
            default -> throw new BusinessException("Unsupported minor unit policy", "UNSUPPORTED_CURRENCY");
        };
        BigDecimal quantity = usage;
        if (terms.packSize() != null) {
            require(positive(terms.packSize()), "INVALID_PACK");
            quantity = usage.divide(terms.packSize(), 0, RoundingMode.CEILING).multiply(terms.packSize());
        }
        List<String> rejected = new ArrayList<>();
        List<String> applied = new ArrayList<>();
        var selected = select(tenant, line, terms, date, quantity, scale, rejected);
        var adjusted = adjust(terms, date, promotions, selected, applied, rejected);
        var net = adjusted.setScale(scale, HALF_UP);
        var checks = check(terms.policy(), quantity, selected.list(), net, scale);
        return new Price(positive(quantity) ? net.divide(quantity, 6, HALF_UP) : null, net, selected.tier(),
                terms.schedule() == null ? "LINE_MINOR_V2" : "TIER_V1", selected.source(),
                List.copyOf(applied), List.copyOf(rejected), checks.approvals(),
                reduction(selected.list(), net), reduction(selected.base(), net), checks.permitted(), checks.margin());
    }

    private record Selection(BigDecimal list, BigDecimal base, String source, Integer tier, boolean locked) {}

    private static Selection select(String tenant, Line line, Terms terms, LocalDate date, BigDecimal quantity,
                                    int scale, List<String> rejected) {
        BigDecimal list;
        Integer tier = null;
        String source;
        if (terms.schedule() != null) {
            var schedule = terms.schedule();
            require(scale == 2 && named(schedule.id()) && schedule.version() > 0, "UNSUPPORTED_SCHEDULE");
            require(quantity.stripTrailingZeros().scale() <= RateTierEvaluator.QUANTITY_SCALE, "UNSUPPORTED_PRECISION");
            var snapshot = new ScheduleSnapshot(schedule.id(), schedule.version(), tenant, line.sku(),
                    schedule.id(), line.currency(), schedule.model(), line.billingUnit(), terms.effectiveFrom(),
                    null, schedule.tiers());
            var result = RateTierEvaluator.evaluate(snapshot, quantity, date);
            list = result.totalAmount();
            if (!result.tierBreakdowns().isEmpty()) tier = result.tierBreakdowns().getLast().tierOrder();
            source = schedule.id() + "@" + schedule.version();
            if (terms.list() != null) rejected.add("LIST:SCHEDULE");
        } else if (terms.list() != null) {
            require(terms.list().signum() >= 0, "INVALID_LIST");
            list = terms.list().multiply(quantity);
            source = "LIST";
        } else {
            Fx fx = terms.fx();
            require(fx != null && positive(fx.rate()) && positive(fx.foreignList()) && named(fx.version()),
                    "MISSING_PRICE");
            require(fx.authorized() && fx.from() != null && fx.through() != null
                    && !date.isBefore(fx.from()) && !date.isAfter(fx.through()), "FX_NOT_COVERED");
            require(!fx.aged() || fx.agedExceptionApproved(), "FX_AGED");
            list = fx.foreignList().multiply(fx.rate()).multiply(quantity);
            source = "FX:" + fx.version();
        }
        if (terms.fx() != null && !source.startsWith("FX:")) rejected.add("FX:LOCAL_PRICE");

        Agreement agreement = terms.agreement();
        boolean locked = terms.lock() != null && date.isBefore(terms.lock().expiry());
        BigDecimal base = list;
        if (agreement != null) {
            require(named(agreement.version()) && positive(agreement.unitPrice())
                    && ("FINAL".equals(agreement.kind()) || ("BASE".equals(agreement.kind())
                    && agreement.allowed() != null)), "AMBIGUOUS_AGREEMENT");
            rejected.add(source + ":AGREEMENT");
            source = agreement.kind() + ":" + agreement.version();
            base = agreement.unitPrice().multiply(quantity);
        }
        if (locked) {
            require(positive(terms.lock().unitPrice()) && agreement == null, "AMBIGUOUS_LOCK");
            rejected.add(source + ":LOCK");
            source = "LOCK";
            base = terms.lock().unitPrice().multiply(quantity);
        }

        return new Selection(list, base, source, tier, locked);
    }

    private static BigDecimal adjust(Terms terms, LocalDate date, boolean promotions, Selection selected,
                                     List<String> applied, List<String> rejected) {
        var agreement = terms.agreement();
        boolean locked = selected.locked();
        var rules = new ArrayList<>(terms.rules());
        if (promotions && terms.promotion() != null && date.isBefore(terms.promotion().expiry())) {
            rules.add(new Adjustment("PROMOTION", Integer.MIN_VALUE, null, "DISCOUNT", terms.promotion().percent()));
        }
        var ids = new HashSet<String>();
        for (var rule : rules) {
            require(rule != null && named(rule.id()) && ids.add(rule.id()), "INVALID_RULE");
        }
        rules.sort(Comparator.comparingInt(Adjustment::priority).reversed().thenComparing(Adjustment::id));
        var groups = new HashSet<String>();
        BigDecimal net = selected.base();
        for (var rule : rules) {
            if (locked || agreement != null && ("FINAL".equals(agreement.kind())
                    || "RESET_LIST".equals(rule.type()) || !agreement.allowed().contains(rule.id()))) {
                rejected.add(rule.id() + (locked ? ":LOCK" : ":AGREEMENT_PROTECTED"));
            } else if (named(rule.exclusiveGroup()) && !groups.add(rule.exclusiveGroup())) {
                rejected.add(rule.id() + ":EXCLUSIVE_GROUP");
            } else {
                require("DISCOUNT".equals(rule.type()) && percentage(rule.percent()), "UNSUPPORTED_RULE");
                net = net.multiply(BigDecimal.ONE.subtract(rule.percent().movePointLeft(2)));
                applied.add(rule.id());
            }
        }
        return net;
    }

    private record Checks(boolean permitted, Margin margin, List<String> approvals) {}

    private static Checks check(Policy policy, BigDecimal quantity, BigDecimal list, BigDecimal net, int scale) {
        if (policy == null || !named(policy.version())) return new Checks(false, null, List.of());
        var approvals = new ArrayList<String>();
        if (policy.ceilingPct() != null) {
            require(percentage(policy.ceilingPct()), "INVALID_CEILING");
            if (positive(list) && below(net, list, policy.ceilingPct())) approvals.add("CEILING");
        }
        if (!"ERP".equals(policy.source()) || !positive(policy.unitCost()) || !percentage(policy.floorPct())
                || policy.floorPct().compareTo(HUNDRED) >= 0) {
            return new Checks(false, null, List.copyOf(approvals));
        }
        BigDecimal cost = policy.unitCost().multiply(quantity);
        // Compare exact products. A rounded display percentage must never clear a floor.
        boolean permitted = !marginBelow(net, cost, policy.floorPct());
        if (policy.guidancePct() != null) {
            require(percentage(policy.guidancePct()), "INVALID_GUIDANCE");
            if (marginBelow(net, cost, policy.guidancePct())) approvals.add("DEAL_DESK");
        }
        var margin = new Margin(net.subtract(cost), cost.movePointRight(2)
                .divide(HUNDRED.subtract(policy.floorPct()), scale, RoundingMode.CEILING), policy.guidanceConfidence());
        return new Checks(permitted, margin, List.copyOf(approvals));
    }

    private static boolean marginBelow(BigDecimal net, BigDecimal cost, BigDecimal pct) {
        return net.multiply(HUNDRED.subtract(pct)).compareTo(cost.multiply(HUNDRED)) < 0;
    }

    private static boolean below(BigDecimal net, BigDecimal list, BigDecimal ceiling) {
        return net.movePointRight(2).compareTo(list.multiply(HUNDRED.subtract(ceiling))) < 0;
    }
}
