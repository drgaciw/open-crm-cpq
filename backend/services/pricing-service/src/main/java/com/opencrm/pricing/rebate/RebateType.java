package com.opencrm.pricing.rebate;

/** Rebate calculation model for a {@link RebateProgram} (DRG-499 / BC-16-04). */
public enum RebateType {
    PERCENT_OF_NET,
    TIERED_VOLUME,
    FLAT_PER_CONTRACT
}
