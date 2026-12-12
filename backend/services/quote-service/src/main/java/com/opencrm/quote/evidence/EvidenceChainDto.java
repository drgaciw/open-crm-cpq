package com.opencrm.quote.evidence;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * GetEvidenceChain(quoteId) result (DRG-312 / BC-20-04).
 *
 * @param complete         true only when no link is MISSING or UNAVAILABLE (and no revision missing evidence)
 * @param links            ordered by stage (configuration, calculation, decision, document), then by time
 * @param quoteVersion     optional revision number when queried via {@code getEvidenceChainForRevision}
 * @param quoteUuid        optional canonical quote UUID when queried via {@code getEvidenceChainForRevision}
 * @param advisoryEvidence optional revision-bound advisory evidence rows (incl. STALE/SUPERSEDED/QUARANTINED)
 * @param missingEvidence  optional explicit missing evidence items reported deterministically without fabrication
 * @param evaluatorInvoked always {@code Boolean.FALSE} on revision queries (100% read-only, zero live evaluator calls)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceChainDto(
        Long quoteId,
        String quoteNumber,
        Instant generatedAt,
        boolean complete,
        List<EvidenceLink> links,
        Integer quoteVersion,
        UUID quoteUuid,
        List<QuoteAdvisoryEvidenceRecord> advisoryEvidence,
        List<String> missingEvidence,
        Boolean evaluatorInvoked) {

    /** Preserves 100% backward compatibility with existing callers and serialized JSON contract. */
    public EvidenceChainDto(
            Long quoteId,
            String quoteNumber,
            Instant generatedAt,
            boolean complete,
            List<EvidenceLink> links) {
        this(quoteId, quoteNumber, generatedAt, complete, links, null, null, null, null, null);
    }
}
