package com.opencrm.quote.evidence;

import java.time.Instant;
import java.util.List;

/**
 * GetEvidenceChain(quoteId) result (DRG-312 / BC-20-04).
 *
 * @param complete true only when no link is MISSING or UNAVAILABLE
 * @param links    ordered by stage (configuration, calculation, decision, document), then by time
 */
public record EvidenceChainDto(
        Long quoteId,
        String quoteNumber,
        Instant generatedAt,
        boolean complete,
        List<EvidenceLink> links) {
}
