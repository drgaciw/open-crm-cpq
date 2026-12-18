package com.opencrm.pricing.managed;

import com.opencrm.rules.model.QuoteLineItemFact;
import java.math.BigDecimal;
import java.util.List;

final class PolicyOutcome {

    private final QuoteLineItemFact line;
    private final BigDecimal unitPrice;
    private final BigDecimal finalPrice;
    private final BigDecimal discountRate;
    private final BigDecimal discountAmount;
    private final BigDecimal surchargeAmount;
    private final String policyRule;
    private final String policyTier;
    private final String skipReason;
    private final List<String> explanationCodes;
    private final BigDecimal before;
    private final BigDecimal after;

    private PolicyOutcome(QuoteLineItemFact line, BigDecimal unitPrice, BigDecimal finalPrice, BigDecimal discountRate,
            BigDecimal discountAmount, BigDecimal surchargeAmount, String policyRule, String policyTier,
            String skipReason, List<String> explanationCodes, BigDecimal before, BigDecimal after) {
        this.line = line;
        this.unitPrice = unitPrice;
        this.finalPrice = finalPrice;
        this.discountRate = discountRate;
        this.discountAmount = discountAmount;
        this.surchargeAmount = surchargeAmount;
        this.policyRule = policyRule;
        this.policyTier = policyTier;
        this.skipReason = skipReason;
        this.explanationCodes = explanationCodes;
        this.before = before;
        this.after = after;
    }

    static PolicyOutcome priced(QuoteLineItemFact line, BigDecimal unitPrice, BigDecimal finalPrice,
            BigDecimal discountRate, BigDecimal discountAmount, BigDecimal surchargeAmount, String policyRule,
            String policyTier, List<String> explanationCodes, BigDecimal before) {
        return new PolicyOutcome(line, unitPrice, finalPrice, discountRate, discountAmount, surchargeAmount,
                policyRule, policyTier, null, explanationCodes, before, finalPrice);
    }

    static PolicyOutcome skipped(QuoteLineItemFact line, String reason, BigDecimal before) {
        return new PolicyOutcome(line, null, null, null, null, null, null, null, reason, List.of(), before, before);
    }

    QuoteLineItemFact line() {
        return line;
    }

    BigDecimal unitPrice() {
        return unitPrice;
    }

    BigDecimal finalPrice() {
        return finalPrice;
    }

    BigDecimal discountRate() {
        return discountRate;
    }

    BigDecimal discountAmount() {
        return discountAmount;
    }

    BigDecimal surchargeAmount() {
        return surchargeAmount;
    }

    String policyRule() {
        return policyRule;
    }

    String policyTier() {
        return policyTier;
    }

    String skipReason() {
        return skipReason;
    }

    List<String> explanationCodes() {
        return explanationCodes;
    }

    BigDecimal before() {
        return before;
    }

    BigDecimal after() {
        return after;
    }
}
