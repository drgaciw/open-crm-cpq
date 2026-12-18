package com.opencrm.contract.usage.rating;

/**
 * DRG-1034 (Pricing A4 / F6) capacity true-up tolerance pricing mode.
 * <ul>
 *   <li>{@link #EXCESS_ONLY}: Default for new contract terms — charges only the exceedance above the
 *       tolerance threshold ({@code measuredUsage - toleranceThreshold}), with no automatic credits or backdating.</li>
 *   <li>{@link #CLIFF}: Explicit signed contract exception — once usage exceeds the tolerance threshold,
 *       charges whole exceedance over contracted entitlement ({@code measuredUsage - entitlement}).</li>
 * </ul>
 */
public enum TrueUpPricingMode {
    EXCESS_ONLY,
    CLIFF
}
