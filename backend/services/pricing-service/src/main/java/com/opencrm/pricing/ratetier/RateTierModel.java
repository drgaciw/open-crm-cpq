package com.opencrm.pricing.ratetier;

/**
 * Quoting-time usage tier rating models (DRG-337 / BC-03-12).
 *
 * <ul>
 *   <li>{@link #GRADUATED} — marginal slice rating per bracket ({@code sliceQty * unitRate + flatFee} when
 *       {@code sliceQty > 0}).</li>
 *   <li>{@link #VOLUME} — all-units rating at the matching bracket's {@code unitRate} plus {@code flatFee}.</li>
 *   <li>{@link #STAIRSTEP} — flat bracket fee ({@code flatFee}) for the matching tier.</li>
 * </ul>
 */
public enum RateTierModel {
    GRADUATED,
    VOLUME,
    STAIRSTEP
}
