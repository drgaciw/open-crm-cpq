package com.opencrm.quote.evidence;

/**
 * DRG-312 (A3.2): Lifecycle status of a persisted quote revision advisory evidence record.
 * Historical {@link #STALE}, {@link #SUPERSEDED}, and {@link #QUARANTINED} records remain visible
 * in revision-bound evidence chain queries without ever invoking an evaluator.
 */
public enum AdvisoryEvidenceStatus {
    CURRENT,
    STALE,
    SUPERSEDED,
    QUARANTINED
}
