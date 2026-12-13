package com.opencrm.crm.event;

import java.util.Locale;

/** What happened to one quote acceptance on one channel (ADR-018 D8 dual run). */
public enum QuoteAcceptedOutcome {
    /** This delivery marked the deal WON. */
    APPLIED,
    /** The acceptance had already been applied, by the other channel or an earlier delivery. */
    DUPLICATE,
    /** The opportunity was absent or archived. No claim was recorded. */
    DEAL_NOT_FOUND,
    /** The delivery could not identify the accepted quote. */
    INVALID_QUOTE,
    /** Another closure already fixed the outcome and commercial values. */
    CLOSED,
    /** The quote has no CRM deal; nothing to do. */
    NO_DEAL,
    /** Processing threw. On Kafka the error handler retries it; on Redis it is lost. */
    FAILED;

    /** Metric tag value, e.g. {@code deal-not-found}. */
    public String tag() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
