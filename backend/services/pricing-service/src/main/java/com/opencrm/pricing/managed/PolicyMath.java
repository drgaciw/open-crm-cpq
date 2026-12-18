package com.opencrm.pricing.managed;

import com.opencrm.pricing.currency.CurrencyRounding;
import com.opencrm.rules.model.QuoteFact;
import com.opencrm.rules.model.QuoteLineItemFact;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Price math for generated Drools. The highest-priority matching decision chooses the conflict mode:
 * {@code EXCLUSIVE} applies that decision alone, and {@code STACK} applies every matching stack decision
 * in priority order. A lower-priority exclusive decision does not run after a stack has already won.
 */
public final class PolicyMath {

    private static final int RATE_SCALE = 4;

    private PolicyMath() {
    }

    public static boolean matches(QuoteLineItemFact line, QuoteFact quote, String encoded) {
        return PolicyExpressions.matches(line, quote, encoded);
    }

    public static PolicyHit hit(QuoteLineItemFact line, String decisionKey, int priority, String conflictPolicy,
            String explanationCode, String floor, String ceiling, String tierSpec) {
        return new PolicyHit(line, decisionKey, priority, conflictPolicy, explanationCode,
                moneyOrNull(floor), moneyOrNull(ceiling), PolicyExpressions.tiers(tierSpec));
    }

    public static void resolve(QuoteLineItemFact line, QuoteFact quote, List<?> hits, List<Object> outcomes,
            CurrencyRounding rounding, PolicyDefinition definition) {
        if (outcomes == null) {
            throw new IllegalArgumentException("Policy outcomes are required");
        }
        for (Object existing : outcomes) {
            if (existing instanceof PolicyOutcome outcome && outcome.line() == line) {
                return;
            }
        }
        List<PolicyHit> mine = hitsFor(line, hits);
        if (mine.isEmpty()) {
            outcomes.add(PolicyOutcome.skipped(line, explain(definition, line, quote), before(line, quote, rounding)));
            return;
        }
        outcomes.add(price(line, quote, select(mine), rounding));
    }

    private static List<PolicyHit> hitsFor(QuoteLineItemFact line, List<?> hits) {
        Map<String, PolicyHit> unique = new LinkedHashMap<>();
        if (hits == null) {
            return List.of();
        }
        for (Object hit : hits) {
            if (hit instanceof PolicyHit policyHit && policyHit.line() == line) {
                unique.putIfAbsent(policyHit.decisionKey(), policyHit);
            }
        }
        return new ArrayList<>(unique.values());
    }

    private static List<PolicyHit> select(List<PolicyHit> hits) {
        List<PolicyHit> ordered = new ArrayList<>(hits);
        ordered.sort(Comparator.comparingInt(PolicyHit::priority).reversed().thenComparing(PolicyHit::decisionKey));
        if ("EXCLUSIVE".equals(ordered.get(0).conflictPolicy())) {
            return List.of(ordered.get(0));
        }
        return ordered.stream().filter(hit -> "STACK".equals(hit.conflictPolicy())).toList();
    }

    private static PolicyOutcome price(QuoteLineItemFact line, QuoteFact quote, List<PolicyHit> hits,
            CurrencyRounding rounding) {
        String currency = quote.getCurrency();
        BigDecimal unit = line.getListPrice();
        BigDecimal extended = null;
        List<String> rules = new ArrayList<>();
        List<String> tiers = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        for (PolicyHit hit : hits) {
            Step step = apply(unit, hit, line.getQuantity(), currency, rounding);
            unit = step.unit();
            extended = step.extended();
            rules.add(hit.decisionKey());
            tiers.add(step.tier());
            codes.add(hit.explanationCode());
        }
        BigDecimal listExtended = rounding.round(
                line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity())), currency);
        BigDecimal delta = listExtended.subtract(extended);
        BigDecimal discount = delta.signum() > 0 ? delta : zero(currency, rounding);
        BigDecimal surcharge = delta.signum() < 0 ? delta.negate() : zero(currency, rounding);
        BigDecimal rate = discount.signum() == 0 || listExtended.signum() == 0
                ? BigDecimal.ZERO.setScale(RATE_SCALE, rounding.mode())
                : discount.divide(listExtended, RATE_SCALE, rounding.mode());
        return PolicyOutcome.priced(line, unit, extended, rate, discount, surcharge,
                String.join(",", rules), String.join(",", tiers), List.copyOf(codes),
                before(line, quote, rounding));
    }

    private static Step apply(BigDecimal unit, PolicyHit hit, int quantity, String currency,
            CurrencyRounding rounding) {
        Tier selected = selectTier(hit.tiers(), quantity);
        if ("GRADUATED".equals(selected.action())) {
            return graduated(unit, hit, quantity, currency, rounding);
        }
        BigDecimal raw = switch (selected.action()) {
            case "PERCENT_OFF" -> unit.multiply(BigDecimal.ONE.subtract(selected.value().movePointLeft(2)));
            case "FIXED_OFF" -> unit.subtract(selected.value());
            case "OVERRIDE" -> selected.value();
            case "SURCHARGE" -> unit.add(selected.value());
            default -> throw new IllegalStateException("Unsupported action " + selected.action());
        };
        BigDecimal priced = rounding.round(clamp(raw, hit.floor(), hit.ceiling()), currency);
        BigDecimal extended = rounding.round(priced.multiply(BigDecimal.valueOf(quantity)), currency);
        return new Step(priced, extended, Integer.toString(selected.minimumQuantity()));
    }

    private static Step graduated(BigDecimal listUnit, PolicyHit hit, int quantity, String currency,
            CurrencyRounding rounding) {
        List<Tier> tiers = hit.tiers();
        BigDecimal extended = BigDecimal.ZERO;
        String tier = null;
        int coveredThrough = 0;
        if (tiers.get(0).minimumQuantity() > 1) {
            int below = Math.min(quantity, tiers.get(0).minimumQuantity() - 1);
            extended = extended.add(rounding.round(listUnit, currency).multiply(BigDecimal.valueOf(below)));
            coveredThrough = below;
        }
        for (int i = 0; i < tiers.size(); i++) {
            int start = Math.max(1, tiers.get(i).minimumQuantity());
            int next = i + 1 < tiers.size() ? tiers.get(i + 1).minimumQuantity() : quantity + 1;
            if (start > quantity) {
                break;
            }
            int from = Math.max(start, coveredThrough + 1);
            int to = Math.min(quantity, next - 1);
            int count = to - from + 1;
            if (count <= 0) {
                continue;
            }
            BigDecimal band = rounding.round(tiers.get(i).value(), currency);
            extended = extended.add(band.multiply(BigDecimal.valueOf(count)));
            coveredThrough = to;
            tier = Integer.toString(tiers.get(i).minimumQuantity());
        }
        extended = rounding.round(extended, currency);
        BigDecimal average = extended.divide(BigDecimal.valueOf(quantity), 8, rounding.mode());
        BigDecimal clamped = clamp(average, hit.floor(), hit.ceiling());
        BigDecimal unit = rounding.round(clamped, currency);
        if (clamped.compareTo(average) != 0) {
            extended = rounding.round(unit.multiply(BigDecimal.valueOf(quantity)), currency);
        }
        return new Step(unit, extended, tier);
    }

    private static Tier selectTier(List<Tier> tiers, int quantity) {
        Tier selected = null;
        for (Tier tier : tiers) {
            if (tier.minimumQuantity() <= quantity) {
                selected = tier;
            }
        }
        if (selected == null) {
            throw new IllegalStateException("Quantity is below every tier");
        }
        return selected;
    }

    private static BigDecimal clamp(BigDecimal unit, BigDecimal floor, BigDecimal ceiling) {
        BigDecimal clamped = unit;
        if (floor != null && clamped.compareTo(floor) < 0) {
            clamped = floor;
        } else if (clamped.signum() < 0) {
            clamped = BigDecimal.ZERO;
        }
        if (ceiling != null && clamped.compareTo(ceiling) > 0) {
            clamped = ceiling;
        }
        return clamped;
    }

    private static String explain(PolicyDefinition definition, QuoteLineItemFact line, QuoteFact quote) {
        for (Decision decision : PolicySchemas.byPriority(definition)) {
            if (!decision.lineItemType().equals(line.getLineItemType())) {
                continue;
            }
            if (quote.getDurationInMonths() < decision.minimumMonths()) {
                return "TERM";
            }
            if (!PolicyExpressions.matches(line, quote, decision.condition())) {
                return "CONDITION";
            }
            if (line.getQuantity() < decision.tiers().get(0).minimumQuantity()) {
                return "QUANTITY";
            }
            throw new IllegalStateException("Decision " + decision.key() + " matched without a Drools hit");
        }
        return "LINE_TYPE";
    }

    private static BigDecimal before(QuoteLineItemFact line, QuoteFact quote, CurrencyRounding rounding) {
        if (line.getFinalPrice() != null) {
            return rounding.round(line.getFinalPrice(), quote.getCurrency());
        }
        return rounding.round(line.getListPrice().multiply(BigDecimal.valueOf(line.getQuantity())), quote.getCurrency());
    }

    private static BigDecimal zero(String currency, CurrencyRounding rounding) {
        return rounding.round(BigDecimal.ZERO, currency);
    }

    private static BigDecimal moneyOrNull(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        return new BigDecimal(raw);
    }

    private record Step(BigDecimal unit, BigDecimal extended, String tier) {
    }
}
