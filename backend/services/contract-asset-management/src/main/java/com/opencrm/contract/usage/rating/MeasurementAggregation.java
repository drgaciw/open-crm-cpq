package com.opencrm.contract.usage.rating;

/**
 * DRG-569 measurement aggregation modes over a rolling capacity true-up window ({@code PEAK} default).
 * {@code P95} uses nearest-rank 95th percentile; {@code END_OF_PERIOD} uses the latest observation in the window.
 */
public enum MeasurementAggregation {
    PEAK,
    AVERAGE,
    SUM,
    P95,
    END_OF_PERIOD
}
