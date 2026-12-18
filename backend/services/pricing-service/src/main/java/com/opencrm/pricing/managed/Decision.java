package com.opencrm.pricing.managed;

import java.math.BigDecimal;
import java.util.List;

/**
 * One line decision. Larger {@code priority} wins. {@code conflictPolicy} is {@code EXCLUSIVE} or {@code STACK}.
 * {@code minimumMonths} is the inclusive term floor. Floor and ceiling clamp the unit price when set.
 */
public record Decision(
        String key,
        String name,
        int priority,
        String explanationCode,
        String lineItemType,
        int minimumMonths,
        List<Tier> tiers,
        BigDecimal floor,
        BigDecimal ceiling,
        String conflictPolicy,
        Condition condition) {

    public Decision {
        tiers = tiers == null ? null : List.copyOf(tiers);
    }
}
