package com.opencrm.contract.usage.rating;

/**
 * DRG-569 / DEC-016 overage rate resolution modes for capacity true-up charges ({@code CONTRACTED} default).
 *
 * <ul>
 *   <li>{@link #CONTRACTED}: uses the contracted {@code overageUnitRate}.</li>
 *   <li>{@link #LIST}: uses {@code listUnitRate} (fails closed if missing or negative; zero silent fallback).</li>
 *   <li>{@link #MULTIPLIER}: uses {@code overageUnitRate * overageMultiplier} (fails closed if multiplier is missing or {@code <= 0}).</li>
 * </ul>
 */
public enum OverageRateMode {
    CONTRACTED,
    LIST,
    MULTIPLIER
}
