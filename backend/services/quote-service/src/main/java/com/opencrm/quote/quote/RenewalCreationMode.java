package com.opencrm.quote.quote;

/**
 * DRG-593 renewal quote creation modes.
 *
 * <ul>
 *   <li>{@link #AUTO_GENERATE}: default mode (also used when omitted/null) — preserves existing
 *       single-line, multi-line, {@code FROM_ACTIVE_ASSETS}, and system renewal kickoff behavior.</li>
 *   <li>{@link #START_FROM_SCRATCH}: rep-only mode for {@link QuoteContinuationRequest.Operation#RENEWAL}
 *       creating an empty persisted renewal draft quote with zero copied line items.</li>
 * </ul>
 */
public enum RenewalCreationMode {
    AUTO_GENERATE,
    START_FROM_SCRATCH;

    public static RenewalCreationMode effective(RenewalCreationMode mode) {
        return mode == null ? AUTO_GENERATE : mode;
    }
}
