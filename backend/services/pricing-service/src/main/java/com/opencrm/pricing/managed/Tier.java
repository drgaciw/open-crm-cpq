package com.opencrm.pricing.managed;

import java.math.BigDecimal;

/**
 * One quantity band. {@code PERCENT_OFF} values are percentage points (12 means 12%).
 * {@code FIXED_OFF}, {@code OVERRIDE}, and {@code SURCHARGE} are per unit.
 * {@code GRADUATED} values are marginal unit prices.
 */
public record Tier(int minimumQuantity, String action, BigDecimal value) {
}
