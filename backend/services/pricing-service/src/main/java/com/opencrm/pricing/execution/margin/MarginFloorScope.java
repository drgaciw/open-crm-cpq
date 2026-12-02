package com.opencrm.pricing.execution.margin;

/**
 * Which product types the 35% per-period margin floor governs (owner decision, DRG-438 / DRG-526).
 *
 * <p>The floor applies to <b>recurring SaaS and support</b> products only. Every other type still gets a computed
 * margin (or a missing-cost reason) in its trace, but never a {@code DEAL_DESK} margin routing. In particular
 * {@code HARDWARE} is excluded: mock cost basis v1 puts it at 20% margin even at list price, so the floor would route
 * every hardware quote.
 *
 * <ul>
 *   <li><b>In scope</b> (floor applies): every {@code SAAS_*} type (pricing and catalog enums), every
 *       {@code SUPPORT_*} type, {@code ONPREM_SUPPORT} and {@code HYBRID_MIGRATION_RAMP} (a SaaS migration ramp).
 *   <li><b>Out of scope</b> (no margin routing): {@code HARDWARE}, {@code ONPREM_PERPETUAL}, {@code ONPREM_CORE},
 *       {@code ONPREM_SERVER}, {@code ONPREM_CAPACITY}, {@code ONPREM_SITE}, {@code ONPREM_MODULE},
 *       {@code ONPREM_MIGRATION}, {@code HYBRID_BUNDLE}, {@code HYBRID_BRIDGE},
 *       {@code HYBRID_PORTABLE}, {@code PROFESSIONAL_SERVICES}, {@code TRAINING}, {@code ADD_ON_*}, {@code CUSTOM},
 *       and any type added later until it is listed here.
 *   <li><b>Unknown</b> (no authoritative product type found for the line): the floor applies. Governance fails closed
 *       rather than exempting a line it cannot classify.
 * </ul>
 *
 * <p>Still open for the owner: recurring {@code HYBRID_PORTABLE} and {@code ADD_ON_*} products are out of scope
 * under the literal "SaaS/support" wording.
 */
public final class MarginFloorScope {

    private MarginFloorScope() {
    }

    public static boolean floorApplies(String productType) {
        if (productType == null) {
            return true;
        }
        return productType.startsWith("SAAS_")
                || productType.startsWith("SUPPORT_")
                || "ONPREM_SUPPORT".equals(productType)
                || "ONPREM_SUBSCRIPTION".equals(productType)
                || "HYBRID_MIGRATION_RAMP".equals(productType);
    }
}
