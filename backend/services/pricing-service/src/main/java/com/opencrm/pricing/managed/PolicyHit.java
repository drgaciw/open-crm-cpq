package com.opencrm.pricing.managed;

import com.opencrm.rules.model.QuoteLineItemFact;
import java.math.BigDecimal;
import java.util.List;

/**
 * A decision the generated Drools matched for one line. Price math stays in Java.
 */
public final class PolicyHit {

    private final QuoteLineItemFact line;
    private final String decisionKey;
    private final int priority;
    private final String conflictPolicy;
    private final String explanationCode;
    private final BigDecimal floor;
    private final BigDecimal ceiling;
    private final List<Tier> tiers;

    public PolicyHit(QuoteLineItemFact line, String decisionKey, int priority, String conflictPolicy,
            String explanationCode, BigDecimal floor, BigDecimal ceiling, List<Tier> tiers) {
        this.line = line;
        this.decisionKey = decisionKey;
        this.priority = priority;
        this.conflictPolicy = conflictPolicy;
        this.explanationCode = explanationCode;
        this.floor = floor;
        this.ceiling = ceiling;
        this.tiers = tiers == null ? List.of() : List.copyOf(tiers);
    }

    public QuoteLineItemFact line() {
        return line;
    }

    public String decisionKey() {
        return decisionKey;
    }

    public int priority() {
        return priority;
    }

    public String conflictPolicy() {
        return conflictPolicy;
    }

    public String explanationCode() {
        return explanationCode;
    }

    public BigDecimal floor() {
        return floor;
    }

    public BigDecimal ceiling() {
        return ceiling;
    }

    public List<Tier> tiers() {
        return tiers;
    }
}
