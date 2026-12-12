package com.opencrm.pricing.releasecheck;

import com.opencrm.pricing.ratetier.RateTierEvaluator.TierSpec;
import com.opencrm.pricing.ratetier.RateTierModel;
import lombok.Builder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Offline snapshot. Both books share one set of customer, product and period facts per line. */
public record ReleasePlan(String book, String baselineVersion, String candidateVersion,
                          boolean promotionsEnabled, List<Line> lines) {
    // DRG-1022: keep old request payloads readable, but never accept a client opt-in.
    public ReleasePlan {
        promotionsEnabled = false;
    }

    @Builder(toBuilder = true)
    public record Line(String lineId, String period, String sku, String billingUnit, String account,
                       String segment, String channel, String region, String currency, LocalDate date,
                       BigDecimal quantity, BigDecimal step, String bundleGroup, Terms baseline, Terms candidate) {}

    /** Expiry dates are exclusive. An absent policy means no margin evidence was supplied. */
    @Builder(toBuilder = true)
    public record Terms(String procedure, String rulesVersion, BigDecimal list, Fx fx, Schedule schedule,
                        LocalDate effectiveFrom, BigDecimal packSize, Lock lock, Promotion promotion,
                        Agreement agreement, List<Adjustment> rules, Policy policy) {}

    public record Schedule(String id, int version, RateTierModel model, List<TierSpec> tiers) {}
    public record Lock(LocalDate expiry, BigDecimal unitPrice) {}
    public record Promotion(LocalDate expiry, BigDecimal percent) {}
    public record Agreement(String version, String kind, BigDecimal unitPrice, List<String> allowed) {}
    public record Adjustment(String id, int priority, String exclusiveGroup, String type, BigDecimal percent) {}
    public record Fx(String version, BigDecimal foreignList, BigDecimal rate, LocalDate from, LocalDate through,
                     boolean authorized, boolean aged, boolean agedExceptionApproved) {}
    public record Policy(String version, BigDecimal unitCost, String source, BigDecimal floorPct,
                         BigDecimal guidancePct, BigDecimal ceilingPct, String guidanceConfidence) {}
}
