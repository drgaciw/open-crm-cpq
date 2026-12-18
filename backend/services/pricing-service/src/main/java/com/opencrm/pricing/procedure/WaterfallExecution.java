package com.opencrm.pricing.procedure;

import java.math.BigDecimal;
import java.util.List;

/**
 * Result of running one procedure version over one line.
 *
 * @param netLinePrice net unit price times quantity
 * @param margin       null when the procedure has no margin stage or it had nothing to report
 */
public record WaterfallExecution(
        String procedureKey,
        int procedureVersion,
        BigDecimal netUnitPrice,
        BigDecimal netLinePrice,
        MarginFacts margin,
        List<PriceElement> elements) {

    public WaterfallExecution {
        elements = List.copyOf(elements);
        if (elements.stream().anyMatch(priceElement -> priceElement.advisory())) {
            throw new IllegalArgumentException("An advisory element is never part of an executed price");
        }
    }
}
