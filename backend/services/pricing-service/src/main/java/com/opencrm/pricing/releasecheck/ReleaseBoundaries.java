package com.opencrm.pricing.releasecheck;

import com.opencrm.pricing.releasecheck.ReleasePlan.Line;
import com.opencrm.pricing.releasecheck.ReleasePlan.Terms;
import com.opencrm.pricing.releasecheck.ReleaseReport.Problem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.opencrm.pricing.releasecheck.ReleasePricing.*;
import static java.math.BigDecimal.ZERO;

/** Generate from the union of both books. The date precision of PricingContext is one day. */
final class ReleaseBoundaries {
    record Probe(Line line, String kind, LocalDate date, BigDecimal quantity, boolean adjacent) {
        Problem problem(String code) {
            return new Problem(line.lineId(), line.period(), date, quantity, code);
        }
    }

    static List<Probe> generate(Line line) {
        require(named(line.lineId()) && named(line.period()) && named(line.sku()) && named(line.account())
                && named(line.channel()) && named(line.segment()) && named(line.region()) && named(line.currency())
                && named(line.billingUnit()) && line.date() != null && line.baseline() != null
                && line.candidate() != null, "INCOMPLETE_EVIDENCE");
        require(line.step() != null && line.step().signum() > 0 && line.step().stripTrailingZeros().scale() <= 4
                && line.quantity() != null && line.quantity().signum() >= 0
                && line.quantity().remainder(line.step()).signum() == 0, "INVALID_QUANTITY");
        List<Probe> probes = new ArrayList<>();
        probes.add(new Probe(line, "REQUEST", line.date(), line.quantity(), false));
        probes.add(new Probe(line, "ZERO", line.date(), ZERO, false));
        probes.add(new Probe(line, "MISSING_QUANTITY", line.date(), null, false));
        for (Terms t : List.of(line.baseline(), line.candidate())) {
            if (t.schedule() != null) {
                var tiers = t.schedule().tiers();
                if (tiers == null || tiers.isEmpty() || tiers.size() > 64) {
                    throw invalidRelease("INVALID_SCHEDULE");
                }
                for (var tier : tiers) {
                    if (tier == null) {
                        throw invalidRelease("INVALID_SCHEDULE");
                    }
                    if (tier.upperBound() != null) quantities(probes, line, "TIER", tier.upperBound());
                }
            }
            if (t.packSize() != null) quantities(probes, line, "PACK", t.packSize());
            if (t.effectiveFrom() != null) dates(probes, line, "EFFECTIVE", t.effectiveFrom());
            if (t.lock() != null) dates(probes, line, "LOCK_EXPIRY", t.lock().expiry());
        }
        return probes.stream().distinct().toList();
    }

    private static void quantities(List<Probe> probes, Line line, String kind, BigDecimal boundary) {
        require(boundary.signum() > 0 && boundary.remainder(line.step()).signum() == 0, "UNSUPPORTED_BOUNDARY");
        String group = kind + ":" + boundary.stripTrailingZeros().toPlainString();
        probes.add(new Probe(line, group, line.date(), boundary.subtract(line.step()), false));
        probes.add(new Probe(line, group, line.date(), boundary, true));
        probes.add(new Probe(line, group, line.date(), boundary.add(line.step()), true));
    }

    private static void dates(List<Probe> probes, Line line, String kind, LocalDate date) {
        if (date == null || !date.isAfter(LocalDate.MIN) || !date.isBefore(LocalDate.MAX)) {
            throw invalidRelease("INVALID_DATE");
        }
        String group = kind + ":" + date;
        for (int day = -1; day <= 1; day++) {
            probes.add(new Probe(line, group, date.plusDays(day), line.quantity(), day != -1));
        }
    }
}
