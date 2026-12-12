package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Shared types for DRG-513 contact and organization enrichment.
 */
public final class EnrichmentModels {

    public static final String CONTACT_TASK_KIND = "enrichment.contact";
    public static final String ORGANIZATION_TASK_KIND = "enrichment.organization";
    public static final String ENRICHMENT_METHOD = "ai-enrichment";
    /** Acquisition-derived evidence kind for public web pages fetched via {@link EnrichmentSafeFetcher}. */
    public static final String WEB_EVIDENCE_KIND = "CITED_WEB_ANSWER";
    /** Matches crm-service {@code EvidenceRequest.primaryObservationKey} max length. */
    public static final int MAX_PRIMARY_OBSERVATION_KEY_LENGTH = 256;

    /** Closed set of ADR-028 evidence kinds accepted by crm-service's fact ledger. */
    public static final Set<String> VALID_EVIDENCE_KINDS = Set.of(
            "EXACT_EMAIL_MATCH",
            "SYNCED_THREAD_REPLY",
            "SIGNATURE_BLOCK",
            "CITED_WEB_ANSWER"
    );

    /** Structured attributes enrichment is permitted to propose through the fact ledger. */
    public static final Set<String> ALLOWED_FIELDS = Set.of(
            "title",
            "industry",
            "company_size",
            "website",
            "linkedin_url",
            "location",
            "summary"
    );

    private EnrichmentModels() {
    }

    public enum SubjectType {
        CONTACT,
        ORGANIZATION
    }

    public enum ConfidenceBand {
        HIGH,
        MEDIUM,
        LOW
    }

    public enum StopReason {
        COMPLETED,
        BUDGET_EXHAUSTED,
        NO_SOURCES,
        DISABLED
    }

    public record EnrichmentPayload(
            String subjectName,
            String domain,
            String email,
            List<String> sourceUrls,
            String reason) {
        public EnrichmentPayload {
            sourceUrls = sourceUrls == null ? List.of() : List.copyOf(sourceUrls);
        }
    }

    public record ReEnrichInput(
            String subjectName,
            String domain,
            String email,
            List<String> sourceUrls,
            String reason) {
        public ReEnrichInput {
            sourceUrls = sourceUrls == null ? List.of() : List.copyOf(sourceUrls);
        }
    }

    public record ReEnrichResponse(
            UUID taskId,
            String kind,
            String subjectType,
            String subjectId,
            String status) {
    }

    public record ExtractedFact(
            String fieldKey,
            String value,
            String evidenceKind,
            String sourceUrl,
            String snippet,
            ConfidenceBand band) {
    }

    public record EnrichmentRunResult(
            UUID taskId,
            String tenantId,
            SubjectType subjectType,
            String subjectId,
            StopReason stopReason,
            String detail,
            int fetchesUsed,
            int llmCallsUsed,
            int charsConsumed,
            int factsProposed,
            List<String> proposedFieldKeys,
            Instant finishedAt) {
        public EnrichmentRunResult {
            proposedFieldKeys = proposedFieldKeys == null ? List.of() : List.copyOf(proposedFieldKeys);
        }
    }

    /**
     * Wire body sent to crm-service {@code POST /api/v1/{contacts|organizations}/{id}/facts}.
     * Deliberately carries NO score or weight (ADR-028 D-02: crm-service computes score and band).
     */
    public record FactProposalBody(
            String fieldKey,
            String value,
            String method,
            List<FactEvidenceBody> evidence) {
        public FactProposalBody {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    /**
     * Evidence item matching crm-service {@code EvidenceRequest}.
     * Deliberately carries NO score, weight, or model confidence (ADR-028 D-02 / DRG-513 A4).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FactEvidenceBody(
            String kind,
            String url,
            Instant observedAt,
            String assertedValue,
            String primaryObservationKey) {
        public FactEvidenceBody(String kind, String url, Instant observedAt, String assertedValue) {
            this(kind, url, observedAt, assertedValue, null);
        }
    }
}
