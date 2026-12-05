package com.opencrm.quote.evidence;

import java.time.Instant;
import java.util.Map;

/**
 * One link of a quote's evidence chain (DRG-312).
 *
 * @param sequence   1-based position in the chain
 * @param reference  what the link points at, e.g. {@code pricing-audit:11}, {@code approval:5}; null when MISSING
 * @param occurredAt when the evidence was recorded; null when unknown or MISSING
 * @param detail     human-readable summary; for MISSING/UNAVAILABLE it says what is absent and why
 * @param links      named API paths to the underlying evidence (e.g. {@code trace}, {@code decision})
 */
public record EvidenceLink(
        int sequence,
        EvidenceStage stage,
        EvidenceStatus status,
        String reference,
        Instant occurredAt,
        String detail,
        Map<String, String> links) {
}
