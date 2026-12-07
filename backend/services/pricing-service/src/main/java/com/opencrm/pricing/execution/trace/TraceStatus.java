package com.opencrm.pricing.execution.trace;

/** {@code pricing_audit_log.trace_status}. Null on rows written before DRG-311. */
public enum TraceStatus {
    /** The whole trace is stored. */
    CAPTURED,
    /** The compressed trace exceeded the cap; only its header (versions, configHash) is stored. Not replayable. */
    OVERFLOW
}
