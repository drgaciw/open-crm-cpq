package com.opencrm.pricing.execution.trace;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.opencrm.pricing.integration.pricebook.ResolveBatchResponse;
import com.opencrm.pricing.waterfall.ContractedUnitPrice;
import com.opencrm.pricing.waterfall.PricingContext;
import com.opencrm.pricing.waterfall.PricingResult;

import java.time.Instant;
import java.util.Map;

/**
 * The recorded inputs and outputs of one priced calculation (DRG-311 / BC-20-03 CaptureTrace). Stored gzip-compressed
 * in {@code pricing_audit_log.calculation_trace}.
 *
 * @param configHash       the configuration hash of the request, null when the request carried none
 * @param priceBookVersion see {@link TraceVersions#priceBookVersion}
 * @param procedureVersion see {@link TraceVersions#procedureVersion}
 * @param pricedAt         the clock instant the calculation started at; replay pins its clock here
 * @param zone             the zone of that clock, which turns the instant into a default pricing date
 * @param context          the pricing context as priced (null in an overflowed, header-only trace)
 * @param priceBook        the price book resolution the calculation used (null in a header-only trace)
 * @param contractedPrices the contracted unit prices supplied by the caller (null in a header-only trace)
 * @param result           the priced result: every line, every waterfall step, metrics and approval state
 *                         (null in a header-only trace)
 */
public record CalculationTrace(
        int traceVersion,
        String configHash,
        String priceBookVersion,
        String procedureVersion,
        Instant pricedAt,
        String zone,
        PricingContext context,
        ResolveBatchResponse priceBook,
        Map<String, ContractedUnitPrice> contractedPrices,
        PricingResult result) {

    /** Default for existing callers. The persisted version is selected per calculation. */
    public static final int CURRENT_VERSION = 1;
    public static final int LATEST_SUPPORTED_VERSION = 2;

    /** The header of this trace without its body: what an overflowed trace keeps. */
    @JsonIgnore
    public CalculationTrace header() {
        return new CalculationTrace(traceVersion, configHash, priceBookVersion, procedureVersion, pricedAt, zone,
                null, null, null, null);
    }

    /** Whether the trace has the inputs and outputs a replay needs. */
    @JsonIgnore
    public boolean replayable() {
        return context != null && result != null && pricedAt != null;
    }
}
