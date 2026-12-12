package com.opencrm.pricing.contracted;

/**
 * DRG-1027 (A1) application mode for a negotiated {@link ContractedPrice}.
 *
 * <ul>
 *   <li>{@link #FINAL}: default fixed negotiated term — replaces list price and suppresses downstream
 *       tier/volume/seller reductions while still allowing margin/governance observation.</li>
 *   <li>{@link #BASE}: explicit stackable base — permits only downstream adjustments enumerated in
 *       {@code allowedAdjustments}.</li>
 * </ul>
 */
public enum ContractedPriceApplicationMode {
    FINAL,
    BASE
}
