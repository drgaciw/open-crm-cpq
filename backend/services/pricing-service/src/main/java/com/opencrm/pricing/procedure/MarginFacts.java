package com.opencrm.pricing.procedure;

import java.math.BigDecimal;

/**
 * Margin at the unit price the margin stage saw.
 *
 * @param marginPct      (unit price - unit cost) / unit price, as a fraction
 * @param position       null when no guidance band applied
 * @param bandSetVersion null when no guidance band applied
 */
public record MarginFacts(BigDecimal marginPct, BandPosition position, String bandSetVersion) {

    public enum BandPosition { BELOW_FLOOR, BELOW_TARGET, WITHIN_BAND, ABOVE_CEILING }
}
