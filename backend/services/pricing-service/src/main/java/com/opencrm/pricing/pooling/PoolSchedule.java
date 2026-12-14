package com.opencrm.pricing.pooling;

import com.opencrm.pricing.contracted.ContractedPriceApplicationMode;
import com.opencrm.pricing.procedure.LineInputs.Adjustment;
import com.opencrm.pricing.procedure.LineInputs.VolumeTier;
import com.opencrm.pricing.product.ProductCategory;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import lombok.Builder;

import java.math.BigDecimal;
import java.util.*;

/** One active, versioned policy per tenant/account/channel/region/currency. Rates are fractions. */
@Builder
public record PoolSchedule(String tenantId, String account, String channel, String region, String currency,
                           String version, Scope scope, String procedureKey, int procedureVersion,
                           String unit, Map<String, BigDecimal> conversions,
                           Set<ProductCategory> qualifiers, Set<ProductCategory> recipients,
                           List<VolumeTier> tiers, Map<String, Terms> terms, boolean countFinal,
                           List<Discount> discounts, BigDecimal ceiling, BigDecimal minimumMargin,
                           BigDecimal guidanceMargin) {
    public enum Scope { LINE, BUNDLE, QUOTE_GROUP, QUOTE }
    public enum Mode { FINAL, BASE }

    /** Keyed by the recorded contract price UUID, not by SKU or a client-supplied agreement. */
    public record Terms(String agreement, Mode mode, Set<String> allowed) {
        public Terms {
            if (agreement == null || agreement.isBlank() || mode == null) {
                throw new IllegalArgumentException("An agreement and FINAL or BASE are required");
            }
            allowed = allowed == null ? Set.of() : Collections.unmodifiableSet(new TreeSet<>(allowed));
        }
    }

    public record Discount(String id, int priority, String exclusiveGroup, BigDecimal rate) {}

    public PoolSchedule {
        scope = scope == null ? Scope.LINE : scope;
        terms = terms == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(terms));
        conversions = conversions == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(conversions));
        qualifiers = Collections.unmodifiableSet(new TreeSet<>(qualifiers));
        recipients = Collections.unmodifiableSet(new TreeSet<>(recipients));
        tiers = tiers.stream().sorted(Comparator.comparingInt((VolumeTier volumeTier) -> volumeTier.fromQuantity()).reversed()).toList();
        discounts = discounts == null ? List.of() : discounts.stream()
                .sorted(Comparator.comparingInt((Discount discount) -> discount.priority()).reversed().thenComparing(discount -> discount.id())).toList();
        if (List.of(tenantId, account, channel, region, currency, version, procedureKey, unit)
                .stream().anyMatch(text -> text.isBlank()) || procedureVersion < 1
                || conversions.containsKey(unit) || conversions.values().stream().anyMatch(f -> f.signum() <= 0)
                || tiers.isEmpty() || tiers.stream().map(volumeTier -> volumeTier.fromQuantity()).distinct().count() != tiers.size()
                || (ceiling != null && invalidRate(ceiling))
                || (guidanceMargin != null && invalidRate(guidanceMargin))
                || (minimumMargin != null && (invalidRate(minimumMargin) || minimumMargin.compareTo(BigDecimal.ONE) == 0))) {
            throw new IllegalArgumentException("Invalid pool keys, conversions, thresholds or limits");
        }
        Set<String> ids = new HashSet<>();
        for (VolumeTier tier : tiers) {
            if (tier.tierId().isBlank() || !ids.add(tier.tierId())) throw new IllegalArgumentException("Invalid tier ID");
        }
        for (Discount discount : discounts) {
            if (discount.id().isBlank() || !ids.add(discount.id()) || invalidRate(discount.rate())) {
                throw new IllegalArgumentException("Invalid discount ID or rate");
            }
        }
    }

    private static boolean invalidRate(BigDecimal rate) {
        return rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0;
    }

    List<Adjustment> adjustments(Terms agreement, ContractedUnitPrice contract) {
        // Match the procedure's BASE permissions before a discount claims its exclusive group.
        Set<String> allowed = new HashSet<>();
        boolean restricted = false;
        if (contract != null && contract.applicationMode() == ContractedPriceApplicationMode.BASE) {
            for (String id : contract.allowedAdjustments()) {
                allowed.add(id.trim().toUpperCase(Locale.ROOT));
            }
            restricted = !allowed.contains("ADJUSTMENTS") && !allowed.contains(Adjustment.Kind.PERCENT_DISCOUNT.name());
        }
        Set<String> taken = new HashSet<>();
        List<Adjustment> winners = new ArrayList<>();
        for (Discount discount : discounts) {
            if (agreement != null && !agreement.allowed().contains(discount.id())) continue;
            if (restricted && !allowed.contains(discount.id().toUpperCase(Locale.ROOT))) continue;
            String group = discount.exclusiveGroup();
            if (group == null || group.isBlank() || taken.add(group)) {
                winners.add(new Adjustment(discount.id(), null, Adjustment.Kind.PERCENT_DISCOUNT,
                        discount.rate(), discount.priority()));
            }
        }
        return List.copyOf(winners);
    }
}
