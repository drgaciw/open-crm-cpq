package com.opencrm.ai.enrichment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.opencrm.ai.enrichment.EnrichmentModels.FactEvidenceBody;
import com.opencrm.ai.enrichment.EnrichmentModels.FactProposalBody;
import com.opencrm.ai.enrichment.EnrichmentModels.SubjectType;
import com.opencrm.security.client.OutboundAuth;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.time.Duration;

/**
 * Fact-ledger-only client for DRG-513 enrichment (ADR-028 D-01).
 *
 * <p>Writes ONLY through crm-service's fact ledger API ({@code POST /api/v1/contacts/{id}/facts}
 * and {@code POST /api/v1/organizations/{id}/facts}) via the allowlisted gateway bearer lane using
 * {@link OutboundAuth#relayUserToken()}. Never sends record-field PUT/PATCH mutations and never
 * sends client-supplied scores or evidence weights.
 */
@Slf4j
@Component
public class EnrichmentFactLedgerClient {

    public record FactWriteOutcome(
            boolean accepted,
            boolean stored,
            String status,
            String band,
            String error,
            boolean retryable,
            Integer httpStatus) {
        public static FactWriteOutcome ok(boolean stored, String status, String band) {
            return new FactWriteOutcome(true, stored, status, band, null, false, 200);
        }

        public static FactWriteOutcome failed(String error) {
            return new FactWriteOutcome(false, false, null, null, error, true, null);
        }

        public static FactWriteOutcome terminalRejection(int httpStatus, String error) {
            return new FactWriteOutcome(false, false, null, null, error, false, httpStatus);
        }

        public static FactWriteOutcome transientFailure(Integer httpStatus, String error) {
            return new FactWriteOutcome(false, false, null, null, error, true, httpStatus);
        }
    }

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public EnrichmentFactLedgerClient(
            @Value("${opencrm.gateway.base-url:http://localhost:8080}") String gatewayBaseUrl,
            ObjectMapper objectMapper,
            OutboundAuth outboundAuth) {
        this(buildRestClient(gatewayBaseUrl, outboundAuth), objectMapper);
    }

    EnrichmentFactLedgerClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    public FactWriteOutcome proposeFact(SubjectType subjectType, long subjectId, FactProposalBody proposal) {
        validateProposal(subjectType, subjectId, proposal);
        String uriTemplate = subjectType == SubjectType.CONTACT
                ? "/api/v1/contacts/{subjectId}/facts"
                : "/api/v1/organizations/{subjectId}/facts";
        try {
            String raw = restClient.post()
                    .uri(uriTemplate, subjectId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(proposal)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                return FactWriteOutcome.ok(true, "RECORDED", null);
            }
            JsonNode envelope = objectMapper.readTree(raw);
            if (!envelope.path("success").asBoolean(true)) {
                String msg = envelope.path("message").asText("Fact ledger rejected proposal");
                return FactWriteOutcome.terminalRejection(200, msg);
            }
            JsonNode data = envelope.path("data");
            boolean stored = data.path("stored").asBoolean(true);
            String status = data.hasNonNull("status") ? data.get("status").asText() : null;
            String band = data.hasNonNull("band") ? data.get("band").asText() : null;
            return FactWriteOutcome.ok(stored, status, band);
        } catch (RestClientResponseException ex) {
            int statusCode = ex.getStatusCode().value();
            boolean transientStatus = statusCode == 408 || statusCode == 429 || statusCode >= 500;
            if (transientStatus) {
                log.warn("Transient fact ledger write failure (HTTP {}) for {} {}: {}",
                        statusCode, subjectType, subjectId, ex.getMessage());
                return FactWriteOutcome.transientFailure(statusCode, ex.getMessage());
            }
            log.info("Terminal fact ledger rejection (HTTP {}) for {} {}: {}",
                    statusCode, subjectType, subjectId, ex.getMessage());
            return FactWriteOutcome.terminalRejection(statusCode, ex.getMessage());
        } catch (RestClientException | IOException ex) {
            log.warn("Transient fact ledger write failure for {} {}: {}", subjectType, subjectId, ex.getMessage());
            return FactWriteOutcome.transientFailure(null, ex.getMessage());
        }
    }

    private static void validateProposal(SubjectType subjectType, long subjectId, FactProposalBody proposal) {
        if (subjectType == null) {
            throw new IllegalArgumentException("subjectType is required");
        }
        if (subjectId <= 0L) {
            throw new IllegalArgumentException("subjectId must be positive");
        }
        if (proposal == null || proposal.fieldKey() == null || proposal.fieldKey().isBlank()) {
            throw new IllegalArgumentException("proposal fieldKey is required");
        }
        if (proposal.value() == null || proposal.value().isBlank()) {
            throw new IllegalArgumentException("proposal value is required");
        }
        if (proposal.evidence() == null || proposal.evidence().isEmpty()) {
            throw new IllegalArgumentException("at least one evidence item is required");
        }
        for (FactEvidenceBody ev : proposal.evidence()) {
            if (ev == null || ev.kind() == null || !EnrichmentModels.VALID_EVIDENCE_KINDS.contains(ev.kind())) {
                throw new IllegalArgumentException("unsupported ADR-028 evidence kind: " + (ev == null ? null : ev.kind()));
            }
            if (ev.primaryObservationKey() != null && ev.primaryObservationKey().length() > EnrichmentModels.MAX_PRIMARY_OBSERVATION_KEY_LENGTH) {
                throw new IllegalArgumentException(
                        "primaryObservationKey exceeds max length " + EnrichmentModels.MAX_PRIMARY_OBSERVATION_KEY_LENGTH);
            }
        }
    }

    private static RestClient buildRestClient(String gatewayBaseUrl, OutboundAuth outboundAuth) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder()
                .baseUrl(gatewayBaseUrl)
                .requestFactory(factory)
                .requestInterceptor(outboundAuth.relayUserToken())
                .build();
    }
}
