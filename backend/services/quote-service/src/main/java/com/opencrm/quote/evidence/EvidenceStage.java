package com.opencrm.quote.evidence;

/** The stages of a quote's evidence chain (DRG-312), in chain order. */
public enum EvidenceStage {
    /** A configured line: the configuration hash the line was priced from. */
    CONFIGURATION,
    /** A recorded pricing calculation (pricing-service audit) and its replayable trace. */
    CALCULATION,
    /** An approval decision on the quote. */
    DECISION,
    /** A generated quote document. */
    DOCUMENT
}
