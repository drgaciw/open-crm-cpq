package com.opencrm.quote.evidence;

/** Whether an evidence link exists. Anything other than PRESENT or NOT_REQUIRED makes the chain incomplete. */
public enum EvidenceStatus {
    /** The evidence exists and is linked. */
    PRESENT,
    /** The evidence should exist and does not. */
    MISSING,
    /** The stage does not apply to this quote (for example no approval was required). */
    NOT_REQUIRED,
    /** The service that holds the evidence could not be read, so its presence is unknown. */
    UNAVAILABLE
}
